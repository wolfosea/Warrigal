package network.columba.app.profile

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.data.groups.ProfileEntity
import network.columba.app.data.groups.TeamConfig
import network.columba.app.data.groups.TeamMemberEntity
import network.columba.app.domain.util.HexCodec
import network.columba.app.groups.GroupService
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.service.PropagationNodeManager
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Enrolment, sending settings to members, and applying settings from the admin. */
@Singleton
@Suppress("LongParameterList", "TooManyFunctions")
class TeamManager
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val groups: GroupService,
        private val settings: SettingsRepository,
        private val interfaces: InterfaceRepository,
        private val interfaceConfig: InterfaceConfigManager,
        private val propagation: PropagationNodeManager,
    ) {
        private val dao by lazy { GroupsDatabase.get(context).dao() }
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val started = AtomicBoolean(false)

        val profile: Flow<ProfileEntity?> get() = dao.observeProfile()
        val team: Flow<List<TeamMemberEntity>> get() = dao.observeTeam()

        fun start() {
            if (!started.compareAndSet(false, true)) return
            scope.launch {
                dao.observeTeamInbox().collect { items ->
                    items.forEach { item ->
                        runCatching { apply(item.body) }.onFailure { Log.w(TAG, "Could not apply team settings", it) }
                        dao.clearTeamInbox(item.sequence)
                    }
                }
            }
        }

        suspend fun setMode(mode: String) = withContext(Dispatchers.IO) { dao.putProfile(ProfileEntity(mode = mode)) }

        /** Become a team member of [adminHash] and ask to be added. */
        suspend fun enrol(adminHash: String) =
            withContext(Dispatchers.IO) {
                require(GroupWire.isHex(adminHash, ADDRESS_LENGTH)) { "That address is not 32 characters of 0-9 and a-f" }
                require(adminHash != groups.me().destinationHash) { "That is your own address" }
                val old = dao.profile()
                val sameAdmin = old?.mode == MEMBER && old.adminHash == adminHash
                dao.putProfile(
                    ProfileEntity(
                        mode = MEMBER,
                        adminHash = adminHash,
                        lastSequence = if (sameAdmin) old?.lastSequence ?: 0 else 0,
                        exitPinHash = old?.exitPinHash.takeIf { sameAdmin },
                    ),
                )
                send(adminHash, JSONObject().put("k", "enrol").put("name", groups.me().name).toString(), "[Team request]")
            }

        /** Returns false when the team PIN is wrong. */
        suspend fun leaveTeam(pin: String): Boolean =
            withContext(Dispatchers.IO) {
                val current = dao.profile() ?: return@withContext true
                if (current.exitPinHash != null && TeamConfig.pinHash(pin) != current.exitPinHash) return@withContext false
                current.adminHash?.let {
                    runCatching { send(it, JSONObject().put("k", "leave").toString(), "[Left the team]") }
                }
                dao.putProfile(ProfileEntity(mode = INDIVIDUAL))
                dao.clearTeamInbox(Long.MAX_VALUE)
                true
            }

        suspend fun confirm(member: TeamMemberEntity) =
            withContext(Dispatchers.IO) { dao.putTeamMember(member.copy(confirmed = true)) }

        suspend fun remove(memberHash: String) = withContext(Dispatchers.IO) { dao.removeTeamMember(memberHash) }

        suspend fun push(config: TeamConfig, members: List<TeamMemberEntity>) =
            withContext(Dispatchers.IO) {
                require(config.isValid()) { "One of the settings is out of range" }
                members.filter { it.confirmed }.forEach { member ->
                    if (member.publicKey.isNotEmpty()) {
                        rnsCore.restoreAnnounceIdentities(
                            listOf(member.memberHash to HexCodec.decodeStrict(member.publicKey)),
                        )
                    }
                    send(member.memberHash, config.encode(), "[Team settings]")
                }
            }

        private suspend fun send(to: String, body: String, label: String) {
            val destination = HexCodec.decodeStrict(to)
            if (rnsCore.recallIdentity(destination) == null) rnsCore.requestPath(destination)
            rnsLxmf.sendLxmfMessageWithMethod(
                destinationHash = destination,
                content = label,
                sourceIdentity = rnsLxmf.getLxmfIdentity().getOrThrow(),
                deliveryMethod = DeliveryMethod.DIRECT,
                tryPropagationOnFail = true,
                extraFields =
                    mapOf(
                        GroupWire.FIELD_CUSTOM_TYPE to GroupWire.TYPE_TEAM,
                        GroupWire.FIELD_CUSTOM_DATA to body,
                    ),
            ).getOrThrow()
        }

        private suspend fun apply(body: String) {
            val current = dao.profile() ?: return
            val admin = current.adminHash ?: return
            if (current.mode != MEMBER) return
            val config = TeamConfig.parse(body) ?: return
            if (config.sequence <= current.lastSequence) return

            config.relay?.let { propagation.setManualRelay(it) }
            config.delivery?.let { settings.saveDefaultDeliveryMethod(it) }
            config.tryPropagation?.let { settings.saveTryPropagationOnFail(it) }
            config.blockUnknown?.let { settings.saveBlockUnknownSenders(it) }
            config.announceHours?.let {
                settings.saveAutoAnnounceIntervalHours(it)
                settings.saveAutoAnnounceEnabled(true)
            }
            config.locationSharing?.let { settings.saveLocationSharingEnabled(it) }
            var restart = false
            config.server?.let {
                applyServer(it)
                restart = true
            }
            config.radio?.let { restart = applyRadio(it) || restart }
            dao.putProfile(current.copy(lastSequence = config.sequence, exitPinHash = config.exitPinHash))
            if (restart) interfaceConfig.applyInterfaceChanges().getOrThrow()
            send(admin, JSONObject().put("k", "ack").put("seq", config.sequence).toString(), "[Team settings applied]")
        }

        private suspend fun applyServer(server: TeamConfig.Server) {
            val wanted = InterfaceConfig.TCPClient(name = SERVER_NAME, targetHost = server.host, targetPort = server.port)
            val existing = interfaces.allInterfaceEntities.first().firstOrNull { it.name == SERVER_NAME }
            if (existing == null) interfaces.insertInterface(wanted) else interfaces.updateInterface(existing.id, wanted)
        }

        private suspend fun applyRadio(radio: TeamConfig.Radio): Boolean {
            val radios = interfaces.allInterfaceEntities.first().filter { it.type == "RNode" }
            radios.forEach { entity ->
                val old = interfaces.entityToConfig(entity) as? InterfaceConfig.RNode ?: return@forEach
                interfaces.updateInterface(
                    entity.id,
                    old.copy(
                        frequency = radio.frequency,
                        bandwidth = radio.bandwidth,
                        spreadingFactor = radio.spreadingFactor,
                        codingRate = radio.codingRate,
                        txPower = radio.txPower,
                    ),
                )
            }
            return radios.isNotEmpty()
        }

        companion object {
            private const val TAG = "TeamManager"
            private const val ADDRESS_LENGTH = 32
            private const val SERVER_NAME = "Team server"
            const val INDIVIDUAL = "individual"
            const val MEMBER = "member"
            const val ADMIN = "admin"
        }
    }
