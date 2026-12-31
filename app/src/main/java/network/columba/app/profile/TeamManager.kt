package network.columba.app.profile

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.data.groups.ProfileEntity
import network.columba.app.data.groups.TeamConfig
import network.columba.app.data.groups.TeamControl
import network.columba.app.data.groups.TeamMemberEntity
import network.columba.app.domain.util.HexCodec
import network.columba.app.domain.util.attemptCatching
import network.columba.app.groups.GroupService
import network.columba.app.repository.InterfaceRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.host.persistence.ReticulumConfigSnapshot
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
        private val transportAdmin: RnsTransportAdmin,
        private val rooms: network.columba.app.rooms.RoomsManager,
    ) {
        private val dao by lazy { GroupsDatabase.get(context).dao() }
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val started = AtomicBoolean(false)
        private val teamRadio by lazy { TeamRadioStore(context) }
        private val radioLock = Mutex()

        val profile: Flow<ProfileEntity?> get() = dao.observeProfile()
        val team: Flow<List<TeamMemberEntity>> get() = dao.observeTeam()

        fun start() {
            if (!started.compareAndSet(false, true)) return
            scope.launch {
                interfaces.allInterfaceEntities
                    .map { all -> all.filter { it.type == "RNode" }.map { it.id } }
                    .distinctUntilChanged()
                    .collect { attemptCatching { matchNewRadios() }.onFailure { Log.w(TAG, "Could not set up the radio", it) } }
            }
            scope.launch {
                dao.observeTeamInbox().collect { items ->
                    items.forEach { item ->
                        attemptCatching { apply(item.body) }.onFailure { Log.w(TAG, "Could not apply team settings", it) }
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
                if (!sameAdmin) teamRadio.clear()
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
                    attemptCatching { send(it, JSONObject().put("k", "leave").toString(), "[Left the team]") }
                }
                dao.putProfile(ProfileEntity(mode = INDIVIDUAL))
                dao.clearTeamInbox(Long.MAX_VALUE)
                teamRadio.clear()
                true
            }

        suspend fun confirm(member: TeamMemberEntity) =
            withContext(Dispatchers.IO) {
                val accepted = member.copy(confirmed = true)
                dao.putTeamMember(accepted)
                mySettings()?.let { push(it, listOf(accepted)) }
                ask(accepted)
            }

        /** Ask a member's phone what it is set to. It answers when it is next reachable. */
        suspend fun ask(member: TeamMemberEntity) =
            withContext(Dispatchers.IO) {
                know(member)
                val request = JSONObject().put("k", "ask").put("seq", System.currentTimeMillis())
                send(member.memberHash, request.toString(), "[Team settings request]")
            }

        /** Change one member's interfaces and app settings. */
        suspend fun control(member: TeamMemberEntity, ops: List<TeamControl.Op>, changes: Map<String, String>) =
            withContext(Dispatchers.IO) {
                require(member.confirmed) { "Accept this member first" }
                TeamControl.settingsProblem(changes)?.let { throw IllegalArgumentException(it) }
                know(member)
                val body = TeamControl.encode(TeamControl.Control(System.currentTimeMillis(), ops, changes))
                send(member.memberHash, body, "[Team settings]")
            }

        private suspend fun know(member: TeamMemberEntity) {
            if (member.publicKey.isNotEmpty()) {
                rnsCore.restoreAnnounceIdentities(listOf(member.memberHash to HexCodec.decodeStrict(member.publicKey)))
            }
        }

        suspend fun remove(memberHash: String) = withContext(Dispatchers.IO) { dao.removeTeamMember(memberHash) }

        /**
         * This phone's radio and server, for members to copy. Null when it has neither.
         * A server only this phone or its own computer can reach is left out.
         */
        suspend fun mySettings(): TeamConfig? =
            withContext(Dispatchers.IO) {
                val all = interfaces.allInterfaceEntities.first().sortedByDescending { it.enabled }
                val radio =
                    all.filter { it.type == "RNode" }
                        .firstNotNullOfOrNull { interfaces.entityToConfig(it) as? InterfaceConfig.RNode }
                val server =
                    all.filter { it.enabled && it.type == "TCPClient" }
                        .mapNotNull { interfaces.entityToConfig(it) as? InterfaceConfig.TCPClient }
                        .firstOrNull { it.targetHost != "localhost" && !it.targetHost.startsWith("127.") }
                if (radio == null && server == null) return@withContext null
                TeamConfig(
                    sequence = System.currentTimeMillis(),
                    keepPin = true,
                    radio =
                        radio?.let {
                            TeamConfig.Radio(
                                it.frequency,
                                it.bandwidth,
                                it.spreadingFactor,
                                it.codingRate,
                                it.txPower,
                                it.networkName?.ifBlank { null },
                                it.passphrase?.ifBlank { null },
                            )
                        },
                    server =
                        server?.let {
                            TeamConfig.Server(
                                it.targetHost,
                                it.targetPort,
                                it.networkName?.ifBlank { null },
                                it.passphrase?.ifBlank { null },
                            )
                        },
                ).takeIf { it.isValid() }
            }

        suspend fun push(config: TeamConfig, members: List<TeamMemberEntity>) =
            withContext(Dispatchers.IO) {
                require(config.isValid()) { "One of the settings is out of range" }
                members.filter { it.confirmed }.forEach { member ->
                    know(member)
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
            val request = attemptCatching { JSONObject(body) }.getOrNull() ?: return
            when (request.optString("k")) {
                // Only answers, so it does not move lastSequence: changes still on their way must count.
                "ask" -> {
                    report(admin, current.lastSequence, null)
                    return
                }
                "control" -> {
                    TeamControl.parseControl(body)?.let { applyControl(current, admin, it) }
                    return
                }
            }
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
            config.radio?.let { restart = keepRadio(it) || restart }
            val pin = if (config.keepPin) current.exitPinHash else config.exitPinHash
            dao.putProfile(current.copy(lastSequence = config.sequence, exitPinHash = pin))
            if (restart) interfaceConfig.applyInterfaceChanges().getOrThrow()
            send(admin, JSONObject().put("k", "ack").put("seq", config.sequence).toString(), "[Team settings applied]")
            report(admin, config.sequence, null)
        }

        /** Everything is checked before anything is changed. */
        private suspend fun applyControl(current: ProfileEntity, admin: String, control: TeamControl.Control) {
            if (control.sequence <= current.lastSequence) return
            dao.putProfile(current.copy(lastSequence = control.sequence))
            val failure =
                attemptCatching {
                    TeamControl.settingsProblem(control.settings)?.let { throw IllegalArgumentException(it) }
                    val before = interfaces.allInterfaceEntities.first()
                    val plan = TeamControl.plan(before.map { it.toIface() }, control.ops)
                    // Throws for anything the app itself would not load.
                    val added = plan.added.map { interfaces.entityToConfig(it.toEntity()) }
                    val changed =
                        plan.changed.map { wanted ->
                            val old = before.first { it.id == wanted.id }
                            old.copy(name = wanted.name, enabled = wanted.enabled, configJson = wanted.json)
                                .also { interfaces.entityToConfig(it) }
                        }

                    val restartForSettings = applySettings(control.settings)
                    plan.removed.forEach { interfaces.deleteInterface(it.id) }
                    changed.forEach { interfaces.updateInterfaceEntity(it) }
                    val addedIds = added.map { interfaces.insertInterface(it) }
                    if (restartForSettings || !plan.isEmpty) {
                        interfaceConfig.applyInterfaceChanges().onFailure {
                            restore(before, plan, addedIds)
                            error("The new interfaces would not start, so the old ones were put back")
                        }
                    }
                }.exceptionOrNull()
            failure?.let { Log.w(TAG, "Could not apply the admin's changes", it) }
            report(admin, control.sequence, failure?.let { it.message ?: "That did not work" })
        }

        private suspend fun restore(before: List<InterfaceEntity>, plan: TeamControl.Plan, addedIds: List<Long>) {
            addedIds.forEach { interfaces.deleteInterface(it) }
            plan.changed.forEach { changed -> interfaces.updateInterfaceEntity(before.first { it.id == changed.id }) }
            plan.removed.forEach { gone ->
                interfaces.insertInterface(interfaces.entityToConfig(before.first { it.id == gone.id }))
            }
            interfaceConfig.applyInterfaceChanges()
        }

        private fun InterfaceEntity.toIface() = TeamControl.Iface(id, type, name, enabled, configJson)

        private fun TeamControl.Iface.toEntity() =
            InterfaceEntity(id = id, name = name, type = type, enabled = enabled, configJson = json)

        /** Returns true when the network service has to restart. */
        @Suppress("CyclomaticComplexMethod")
        private suspend fun applySettings(changes: Map<String, String>): Boolean {
            var restart = false
            for ((key, value) in changes) {
                when (key) {
                    "delivery" -> settings.saveDefaultDeliveryMethod(value)
                    "try_propagation" -> settings.saveTryPropagationOnFail(value.toBoolean())
                    "relay_auto" -> if (value.toBoolean()) propagation.enableAutoSelect()
                    "relay" -> if (value.isEmpty()) propagation.clearRelay() else propagation.setManualRelay(value)
                    "auto_retrieve" -> settings.saveAutoRetrieveEnabled(value.toBoolean())
                    "retrieve_seconds" -> settings.saveRetrievalIntervalSeconds(value.toInt())
                    "auto_announce" -> settings.saveAutoAnnounceEnabled(value.toBoolean())
                    "announce_hours" -> settings.saveAutoAnnounceIntervalHours(value.toInt())
                    "block_unknown" -> settings.saveBlockUnknownSenders(value.toBoolean())
                    "size_limit_kb" -> {
                        settings.saveIncomingMessageSizeLimitKb(value.toInt())
                        rnsLxmf.setIncomingMessageSizeLimit(value.toInt())
                        ReticulumConfigSnapshot.updateIncomingMessageSizeLimitKb(context, value.toLong())
                    }
                    "location_sharing" -> settings.saveLocationSharingEnabled(value.toBoolean())
                    "location_precision" -> settings.saveLocationPrecisionRadius(value.toInt())
                    "notifications" -> settings.saveNotificationsEnabled(value.toBoolean())
                    "battery" -> {
                        transportAdmin.setBatteryProfile(BatteryProfile.fromName(value))
                        settings.saveBatteryProfile(BatteryProfile.fromName(value))
                    }
                    "transport" -> {
                        settings.saveTransportNodeEnabled(value.toBoolean())
                        restart = true
                    }
                    "discover" -> {
                        settings.saveDiscoverInterfacesEnabled(value.toBoolean())
                        restart = true
                    }
                    "discover_count" -> {
                        settings.saveAutoconnectDiscoveredCount(value.toInt())
                        restart = true
                    }
                }
            }
            changes["rooms_hub"]?.takeIf { it.isNotEmpty() }?.let { rooms.addFromAdmin(it, changes["rooms_room"].orEmpty()) }
            return restart
        }

        private suspend fun currentSettings(): Map<String, String> =
            buildMap {
                put("delivery", settings.defaultDeliveryMethodFlow.first())
                put("try_propagation", settings.tryPropagationOnFailFlow.first().toString())
                put("relay_auto", settings.autoSelectPropagationNodeFlow.first().toString())
                put("relay", settings.manualPropagationNodeFlow.first().orEmpty())
                put("auto_retrieve", settings.autoRetrieveEnabledFlow.first().toString())
                put("retrieve_seconds", settings.retrievalIntervalSecondsFlow.first().toString())
                put("auto_announce", settings.autoAnnounceEnabledFlow.first().toString())
                put("announce_hours", settings.autoAnnounceIntervalHoursFlow.first().toString())
                put("block_unknown", settings.blockUnknownSendersFlow.first().toString())
                put("size_limit_kb", settings.getIncomingMessageSizeLimitKb().toString())
                put("location_sharing", settings.locationSharingEnabledFlow.first().toString())
                put("location_precision", settings.locationPrecisionRadiusFlow.first().toString())
                put("notifications", settings.notificationsEnabledFlow.first().toString())
                put("battery", settings.batteryProfileFlow.first().name)
                put("transport", settings.transportNodeEnabledFlow.first().toString())
                put("discover", settings.discoverInterfacesEnabledFlow.first().toString())
                put("discover_count", settings.autoconnectDiscoveredCountFlow.first().coerceAtLeast(0).toString())
                val hub = rooms.state.value.hubs.firstOrNull()
                put("rooms_hub", hub?.address.orEmpty())
                put("rooms_room", hub?.rooms?.keys?.firstOrNull().orEmpty())
            }

        private suspend fun report(admin: String, sequence: Long, error: String?) {
            val report =
                TeamControl.Report(
                    appliedSequence = sequence,
                    time = System.currentTimeMillis(),
                    interfaces =
                        interfaces.allInterfaceEntities.first()
                            .take(TeamControl.MAX_INTERFACES)
                            .map { TeamControl.describe(it.toIface()) },
                    settings = currentSettings(),
                    error = error,
                )
            send(admin, TeamControl.encode(report), "[Team phone settings]")
        }

        /** Uses a connection the member already has to that server, rather than adding a second one. */
        private suspend fun applyServer(server: TeamConfig.Server) {
            val all = interfaces.allInterfaceEntities.first()
            val named = all.firstOrNull { it.name == SERVER_NAME }
            val same =
                all.filter { it.type == "TCPClient" }.firstOrNull { entity ->
                    val config = interfaces.entityToConfig(entity) as? InterfaceConfig.TCPClient
                    config?.targetHost == server.host && config.targetPort == server.port
                }
            val existing = same ?: named
            val old = existing?.let { interfaces.entityToConfig(it) as? InterfaceConfig.TCPClient }
            val wanted =
                (old ?: InterfaceConfig.TCPClient(name = SERVER_NAME, targetHost = server.host, targetPort = server.port)).copy(
                    enabled = true,
                    targetHost = server.host,
                    targetPort = server.port,
                    networkName = server.networkName ?: old?.networkName,
                    passphrase = server.passphrase ?: old?.passphrase,
                )
            if (existing == null) interfaces.insertInterface(wanted) else interfaces.updateInterface(existing.id, wanted)
        }

        private suspend fun keepRadio(radio: TeamConfig.Radio): Boolean =
            radioLock.withLock {
                teamRadio.radio = radio
                val radios = interfaces.allInterfaceEntities.first().filter { it.type == "RNode" }
                applyRadio(radio, radios)
                teamRadio.matched = radios.map { it.id }.toSet()
                radios.isNotEmpty()
            }

        /** A member has connected a radio since the settings arrived. */
        private suspend fun matchNewRadios() =
            radioLock.withLock {
                if (dao.profile()?.mode != MEMBER) return@withLock
                val radio = teamRadio.radio ?: return@withLock
                val fresh =
                    interfaces.allInterfaceEntities.first()
                        .filter { it.type == "RNode" && it.id !in teamRadio.matched }
                if (fresh.isEmpty()) return@withLock
                applyRadio(radio, fresh)
                teamRadio.matched = teamRadio.matched + fresh.map { it.id }
                interfaceConfig.applyInterfaceChanges().getOrThrow()
            }

        private suspend fun applyRadio(radio: TeamConfig.Radio, radios: List<InterfaceEntity>) {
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
                        networkName = radio.networkName ?: old.networkName,
                        passphrase = radio.passphrase ?: old.passphrase,
                    ),
                )
            }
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
