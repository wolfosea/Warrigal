package network.columba.app.rooms

import android.content.Context
import android.util.Base64
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsLxmf
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

enum class RoomsStatus { OFFLINE, CONNECTING, ONLINE }

data class RoomsState(
    val hubs: List<Hub> = emptyList(),
    val nickname: String = "",
    /** The hub being connected to, or connected. Null when the user has not asked for one. */
    val hub: Hub? = null,
    val status: RoomsStatus = RoomsStatus.OFFLINE,
    val hubName: String? = null,
    val rooms: List<Room> = emptyList(),
    val listed: List<ListedRoom> = emptyList(),
    val notices: List<String> = emptyList(),
    val openRoom: String? = null,
    val problem: String? = null,
)

/**
 * Keeps one hub connection going: connects, joins the saved rooms, and
 * reconnects when the link drops, until the user disconnects.
 */
@Singleton
@Suppress("TooManyFunctions")
class RoomsManager
    @Inject
    constructor(
        @ApplicationContext context: Context,
        private val rnsLxmf: RnsLxmf,
        private val identities: IdentityRepository,
    ) {
        private val store = RoomsStore(context)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val lock = Mutex()
        private val mutableState = MutableStateFlow(RoomsState(hubs = store.hubs(), nickname = store.nickname))
        val state: StateFlow<RoomsState> = mutableState.asStateFlow()

        private var job: Job? = null
        @Volatile private var session: RrcSession? = null
        private var linkId = 0L

        /** Passwords for rooms being joined, kept only if the hub lets us in. */
        private val pendingKeys = mutableMapOf<String, String>()

        fun addHub(address: String, name: String) {
            store.put(address, name.trim())
            mutableState.value = mutableState.value.copy(hubs = store.hubs())
        }

        /** A hub, and perhaps a room on it, sent by the team admin. A saved password is not overwritten. */
        fun addFromAdmin(
            address: String,
            room: String,
        ) {
            addHub(address, "")
            val name = RrcSession.roomName(room)
            val saved = store.hubs().firstOrNull { it.address == address }?.rooms.orEmpty()
            if (name.isNotEmpty() && name !in saved) store.putRoom(address, name, "")
            mutableState.value = mutableState.value.copy(hubs = store.hubs())
        }

        fun removeHub(address: String) {
            if (mutableState.value.hub?.address == address) disconnect()
            store.remove(address)
            mutableState.value = mutableState.value.copy(hubs = store.hubs())
        }

        /** The name chosen when the app was set up, used in rooms unless another is saved. */
        val displayName: Flow<String> = identities.activeIdentity.map { it?.displayName.orEmpty() }

        private val mutableHeard = MutableStateFlow(store.heard())
        val heard: StateFlow<List<HeardHub>> = mutableHeard.asStateFlow()

        /** Collect the hubs that have announced since last asked. Quietly does nothing before the network is up. */
        suspend fun refreshHeard() {
            val found =
                try {
                    val array = call(JSONObject().put("op", "hubs")).getJSONArray("hubs")
                    (0 until array.length()).mapNotNull { index ->
                        val item = array.getJSONObject(index)
                        val address = RoomsStore.address(item.getString("hub")) ?: return@mapNotNull null
                        val name = HubDiscovery.name(decode(item.getString("d"))) ?: return@mapNotNull null
                        val at = System.currentTimeMillis() - item.getLong("ago") * 1000
                        HeardHub(address, name.ifEmpty { "Hub ${address.take(8)}" }, at)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d(TAG, "Could not ask for hubs", e)
                    return
                }
            if (found.isEmpty()) return
            val merged = HubDiscovery.merge(mutableHeard.value, found)
            store.saveHeard(merged)
            mutableHeard.value = merged
        }

        fun setNickname(nickname: String) {
            store.nickname = RrcSession.clean(nickname, MAX_NICK).trim()
            if (store.nickname.isNotEmpty()) {
                session?.nick = store.nickname
            } else {
                scope.launch {
                    val own = identities.getActiveIdentitySync()?.displayName.orEmpty()
                    session?.nick = RrcSession.clean(own, MAX_NICK)
                }
            }
            mutableState.value = mutableState.value.copy(nickname = store.nickname)
        }

        fun connect(address: String) {
            val hub = store.hubs().firstOrNull { it.address == address } ?: return
            val previous = job
            previous?.cancel()
            session = null
            mutableState.value =
                RoomsState(hubs = store.hubs(), nickname = store.nickname, hub = hub, status = RoomsStatus.CONNECTING)
            job =
                scope.launch {
                    previous?.join()
                    keepConnected(hub.address)
                }
        }

        fun disconnect() {
            job?.cancel()
            job = null
            session = null
            val id = linkId
            scope.launch {
                lock.withLock {
                    pendingKeys.clear()
                    call(JSONObject().put("op", "close").put("id", id))
                }
            }
            mutableState.value = RoomsState(hubs = store.hubs(), nickname = store.nickname)
        }

        fun join(room: String, key: String) =
            act { session ->
                val name = RrcSession.roomName(room)
                pendingKeys[name] = key
                listOf(session.join(name, key))
            }

        fun leave(room: String) =
            act { session ->
                state.value.hub?.let { store.removeRoom(it.address, room) }
                listOf(session.leave(room))
            }

        fun say(room: String, text: String) = act { listOf(it.say(room, text)) }

        fun refreshList() = act { listOf(it.listRequest()) }

        fun open(room: String?) =
            act {
                it.openRoom = room
                emptyList()
            }

        fun clearProblem() {
            session?.error = null
            mutableState.value = mutableState.value.copy(problem = null)
        }

        /** Change the session and send what it asks for. */
        private fun act(change: (RrcSession) -> List<ByteArray>) {
            scope.launch {
                lock.withLock {
                    val current = session ?: return@withLock
                    try {
                        change(current).forEach { send(it) }
                        publish(current)
                    } catch (e: IllegalArgumentException) {
                        mutableState.value = mutableState.value.copy(problem = e.message)
                    }
                }
            }
        }

        private suspend fun keepConnected(address: String) {
            var failures = 0
            while (scope.isActive) {
                val problem =
                    try {
                        oneConnection(address) { failures = 0 }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Hub connection failed", e)
                        e.message ?: "Could not connect"
                    }
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Hub connection ended: $problem")
                mutableState.value =
                    mutableState.value.copy(status = RoomsStatus.CONNECTING, problem = "$problem. Trying again.")
                delay(RETRY_MS[minOf(failures, RETRY_MS.lastIndex)].coerceAtLeast(MIN_RETRY_MS))
                failures++
            }
        }

        /** Runs until the link drops, and returns why it did. */
        private suspend fun oneConnection(
            address: String,
            onWelcome: () -> Unit,
        ): String {
            val opened = call(JSONObject().put("op", "open").put("hub", address))
            val id = opened.getLong("id")
            linkId = id
            val self = hexBytes(opened.getString("self"))
            val nick =
                store.nickname.ifBlank { identities.getActiveIdentitySync()?.displayName.orEmpty() }
            val current = RrcSession(self, RrcSession.clean(nick, MAX_NICK))
            lock.withLock {
                session?.let { current.restore(it.rooms, it.openRoom) }
                session = current
            }
            var welcomed = false
            var helloAt = 0L
            var helloCount = 0
            while (true) {
                val events = call(JSONObject().put("op", "poll").put("id", id).put("wait", POLL_SECONDS)).getJSONArray("events")
                lock.withLock {
                    for (index in 0 until events.length()) {
                        val event = events.getJSONObject(index)
                        when (event.getString("e")) {
                            "up" -> helloAt = 1L
                            "data" -> current.receive(decode(event.getString("d"))).forEach { send(it) }
                            "resource" -> current.receiveResource(decode(event.getString("d")))
                            "down" -> return event.optString("reason", "Disconnected")
                        }
                    }
                    if (current.welcomed && !welcomed) {
                        welcomed = true
                        onWelcome()
                        send(current.listRequest())
                        store.hubs().firstOrNull { it.address == address }?.rooms?.forEach { (room, key) ->
                            pendingKeys[room] = key
                            send(current.join(room, key))
                        }
                    } else if (!welcomed && helloAt != 0L && System.currentTimeMillis() - helloAt > HELLO_RETRY_MS) {
                        if (helloCount == HELLO_TRIES) return "The hub did not say hello"
                        helloCount++
                        helloAt = System.currentTimeMillis()
                        send(current.hello())
                    }
                    saveJoined(address, current)
                    publish(current)
                }
            }
        }

        private fun saveJoined(address: String, current: RrcSession) {
            current.rooms.filter { it.joined }.forEach { room ->
                pendingKeys.remove(room.name)?.let { store.putRoom(address, room.name, it) }
            }
        }

        private fun publish(current: RrcSession) {
            if (session !== current) return
            val hubs = store.hubs()
            mutableState.value =
                mutableState.value.copy(
                    hubs = hubs,
                    hub = hubs.firstOrNull { it.address == mutableState.value.hub?.address } ?: mutableState.value.hub,
                    status = if (current.welcomed) RoomsStatus.ONLINE else RoomsStatus.CONNECTING,
                    hubName = current.hubName,
                    rooms = current.rooms,
                    listed = current.listedRooms,
                    notices = current.hubNotices,
                    openRoom = current.openRoom,
                    problem = current.error,
                )
        }

        private suspend fun send(packet: ByteArray) {
            val result =
                call(
                    JSONObject()
                        .put("op", "send")
                        .put("id", linkId)
                        .put("d", Base64.encodeToString(packet, Base64.NO_WRAP)),
                )
            result.optString("error").takeIf { it.isNotEmpty() }?.let { session?.error = it }
        }

        private suspend fun call(request: JSONObject): JSONObject = JSONObject(rnsLxmf.hubLink(request.toString()).getOrThrow())

        private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

        private fun hexBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        private companion object {
            const val TAG = "RoomsManager"
            const val MAX_NICK = 32
            const val POLL_SECONDS = 1
            const val HELLO_RETRY_MS = 10_000L
            const val HELLO_TRIES = 3
            const val MIN_RETRY_MS = 5_000L
            val RETRY_MS = longArrayOf(MIN_RETRY_MS, 15_000, 30_000, 60_000)
        }
    }
