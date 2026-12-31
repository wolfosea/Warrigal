package network.columba.app.groups

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException
import network.columba.app.domain.util.attemptCatching
import network.columba.app.service.PropagationNodeManager
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.groups.GroupRelay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import network.columba.app.data.db.dao.PeerIconDao
import network.columba.app.data.db.entity.PeerIconEntity
import network.columba.app.data.groups.GroupCatchupEntity
import network.columba.app.data.groups.GroupDeliveryEntity
import network.columba.app.data.groups.GroupMemberDeliveryEntity
import network.columba.app.data.groups.GroupRosterEntity
import network.columba.app.data.groups.GroupEntity
import network.columba.app.data.groups.GroupMemberEntity
import network.columba.app.data.groups.GroupOutboxEntity
import network.columba.app.data.groups.GroupRules
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.BuildConfig
import network.columba.app.repository.InterfaceRepository
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.data.repository.Message
import network.columba.app.domain.util.HexCodec
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.IconAppearance
import network.columba.app.rns.api.util.LxmfFields
import network.columba.app.rns.host.groups.GroupInbound
import network.columba.app.viewmodel.buildFieldsJson
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** A picture, file or voice note going to a group. */
class GroupAttachment(
    /** [IMAGE], [FILE] or [AUDIO]. */
    val kind: String,
    /** Image format, file name, or LXMF audio mode. */
    val meta: String,
    val data: ByteArray,
) {
    companion object {
        const val IMAGE = "image"
        const val FILE = "file"
        const val AUDIO = "audio"
    }
}

/** Creates groups and sends to them. Incoming traffic is handled by [GroupInbound]. */
@Singleton
@Suppress("TooManyFunctions")
class GroupService
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val conversations: ConversationRepository,
        private val contacts: ContactRepository,
        private val identities: IdentityRepository,
        private val peerIcons: PeerIconDao,
        private val relayNodes: PropagationNodeManager,
        private val interfaces: InterfaceRepository,
    ) {
        private val dao by lazy { GroupsDatabase.get(context).dao() }
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val started = AtomicBoolean(false)
        private val sending = Mutex()
        private var hostingRelay = false

        /** Delivery reports that arrived before we had recorded the send. */
        private val earlyStatus = ConcurrentHashMap<String, String>()

        /** Members a link has worked to since the app started or changed networks. */
        private val linked: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Sends over a link still awaiting their report, by message hash. */
        private val linkSends = ConcurrentHashMap<String, String>()

        /** Watches delivery reports and returning members. Safe to call repeatedly. */
        fun start() {
            if (!started.compareAndSet(false, true)) return
            keepRunning("delivery") { rnsLxmf.observeDeliveryStatus().collect { onDelivery(it) } }
            keepRunning("announce") {
                rnsCore.observeAnnounces().collect { resendFailed(HexCodec.encode(it.destinationHash)) }
            }
            keepRunning("roster") {
                dao.observeNeedingBroadcast().collect { pending -> pending.forEach { rebroadcast(it) } }
            }
            keepRunning("relay") { watchRelay() }
            keepRunning("catch up") { watchCatchups() }
            scope.launch { restoreMemberKeys() }
            attemptCatching { watchNetwork() }.onFailure { Log.w(TAG, "Could not watch the network", it) }
        }

        /** A new network breaks open links. */
        private fun watchNetwork() {
            context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = linked.clear()
                },
            )
        }

        private fun keepRunning(label: String, block: suspend () -> Unit) {
            scope.launch {
                while (true) {
                    attemptCatching { block() }.onFailure { Log.w(TAG, "Group $label watcher stopped", it) }
                    delay(RESTART_DELAY_MS)
                }
            }
        }

        suspend fun create(
            name: String,
            members: List<Pair<String, String>>,
            relay: GroupWire.Relay = GroupWire.Relay(GroupRelay.NONE),
        ): String =
            withContext(Dispatchers.IO) {
                val me = me()
                require(members.isNotEmpty()) { "Pick at least one person" }
                require(members.size < GroupWire.MAX_MEMBERS) { "Too many people" }
                val groupId = newId()
                val group =
                    GroupEntity(
                        groupId,
                        me.identityHash,
                        GroupWire.cleanName(name).ifEmpty { "Group" },
                        me.destinationHash,
                        1,
                        GroupRules.STATE_ACTIVE,
                        relayMode = relay.mode,
                        relayServer = relay.server.takeIf { GroupRelay.usesServer(relay.mode) }.orEmpty(),
                        useRelay = relay.mode != GroupRelay.NONE,
                    )
                if (group.useRelay) stopFollowingOtherRelays(group)
                dao.putGroup(group)
                dao.putMember(memberEntity(groupId, me.identityHash, me.destinationHash, me.name, me.publicKey, true))
                members.forEach { (hash, memberName) ->
                    dao.putMember(memberEntity(groupId, me.identityHash, hash, memberName, publicKeyFor(hash), false))
                }
                note(group, "You created ${group.name}.")
                broadcastRoster(group)
                groupId
            }

        /** The admin changes what the group is called and what it looks like, for everyone. */
        suspend fun customise(groupId: String, name: String, icon: GroupWire.Icon?) =
            withContext(Dispatchers.IO) {
                val me = me()
                val group = dao.group(groupId, me.identityHash) ?: return@withContext
                require(group.adminHash == me.destinationHash) { "Only the group admin can do that" }
                val cleaned = GroupWire.cleanName(name).ifEmpty { group.name }
                if (icon == null) {
                    peerIcons.deleteIcon(groupId)
                } else {
                    peerIcons.upsertIcon(
                        PeerIconEntity(groupId, icon.name, icon.foreground, icon.background, System.currentTimeMillis()),
                    )
                }
                val updated = group.copy(name = cleaned, revision = group.revision + 1)
                dao.putGroup(updated)
                // The note is also what renames the chat in the list.
                if (cleaned != group.name) note(updated, "You renamed the group to $cleaned.")
                broadcastRoster(updated)
            }

        /** The admin changes where the group's messages wait, for everyone. */
        suspend fun setRelay(groupId: String, relay: GroupWire.Relay) =
            withContext(Dispatchers.IO) {
                val me = me()
                val group = dao.group(groupId, me.identityHash) ?: return@withContext
                require(group.adminHash == me.destinationHash) { "Only the group admin can do that" }
                val updated =
                    group.copy(
                        relayMode = relay.mode,
                        relayServer = relay.server.takeIf { GroupRelay.usesServer(relay.mode) }.orEmpty(),
                        relayPhone = group.relayPhone.takeIf { GroupRelay.usesPhone(relay.mode) }.orEmpty(),
                        useRelay = relay.mode != GroupRelay.NONE,
                        revision = group.revision + 1,
                    )
                if (updated.useRelay) stopFollowingOtherRelays(updated)
                dao.putGroup(updated)
                note(updated, "You changed the offline message holder.")
                broadcastRoster(updated)
            }

        /** A member agrees to send through the group's relay. */
        suspend fun followRelay(groupId: String) =
            withContext(Dispatchers.IO) {
                val group = dao.group(groupId, me().identityHash) ?: return@withContext
                stopFollowingOtherRelays(group)
                dao.putGroup(group.copy(useRelay = true))
            }

        /** A phone has one relay, so only one group can choose it. */
        private suspend fun stopFollowingOtherRelays(keep: GroupEntity) {
            dao.observeGroups().first()
                .filter { it.useRelay && it.groupId != keep.groupId && it.identityHash == keep.identityHash }
                .forEach { dao.putGroup(it.copy(useRelay = false)) }
        }

        /**
         * Hosts the relay while a group this phone created needs it, and keeps the phone
         * pointed at the followed group's relay. Restarts whenever a relay setting changes.
         */
        private suspend fun watchRelay() {
            combine(dao.observeGroups(), identities.activeIdentity) { groups, identity ->
                groups.filter {
                    it.identityHash == identity?.identityHash && it.state == GroupRules.STATE_ACTIVE
                }.map { it.copy(revision = 0, needsBroadcast = false) }
            }.distinctUntilChanged().collectLatest { groups ->
                while (true) {
                    val result = attemptCatching { relayTick(groups) }
                    result.exceptionOrNull()?.let {
                        if (it is CancellationException) throw it
                        Log.w(TAG, "Could not update the relay", it)
                    }
                    val switching = groups.any { it.useRelay && it.relayMode == GroupRelay.HYBRID }
                    delay(
                        when {
                            result.isFailure -> RELAY_RETRY_MS
                            switching -> RELAY_CHECK_MS
                            else -> RELAY_REFRESH_MS
                        },
                    )
                }
            }
        }

        private suspend fun relayTick(groups: List<GroupEntity>) {
            if (groups.isEmpty() && !hostingRelay) return
            val me = me()
            val hosted = groups.filter { it.adminHash == me.destinationHash && GroupRelay.usesPhone(it.relayMode) }
            if (hosted.isNotEmpty()) {
                val node = rnsLxmf.setRelayHosting(true).getOrThrow() ?: return
                hostingRelay = true
                hosted.filter { it.relayPhone != node }
                    .forEach { scope.launch { publishPhoneRelay(it.groupId, node) } }
            } else if (hostingRelay) {
                rnsLxmf.setRelayHosting(false).getOrThrow()
                hostingRelay = false
            }
            val followed = groups.firstOrNull { it.useRelay } ?: return
            val isAdmin = followed.adminHash == me.destinationHash
            val serverReachable =
                followed.relayMode != GroupRelay.HYBRID || isAdmin || followed.relayServer.isEmpty() ||
                    rnsLxmf.isRelayReachable(HexCodec.decodeStrict(followed.relayServer)).getOrDefault(false)
            val target = GroupRelay.wanted(followed, isAdmin, serverReachable) ?: return
            if (rnsLxmf.getOutboundPropagationNode().getOrNull() != target) {
                relayNodes.setManualRelayByHash(target, "${followed.name} offline holder")
            }
        }

        private suspend fun publishPhoneRelay(groupId: String, node: String) {
            val me = me()
            val group = dao.group(groupId, me.identityHash) ?: return
            val updated = group.copy(relayPhone = node, revision = group.revision + 1)
            dao.putGroup(updated)
            broadcastRoster(updated)
        }

        suspend fun addMember(groupId: String, hash: String, name: String) =
            changeAsAdmin(groupId) { group, current ->
                require(current.size < GroupWire.MAX_MEMBERS) { "Too many people" }
                dao.putMember(memberEntity(groupId, group.identityHash, hash, name, publicKeyFor(hash), false))
                emptyList()
            }

        suspend fun removeMember(groupId: String, hash: String) =
            changeAsAdmin(groupId) { group, _ ->
                dao.removeMember(groupId, group.identityHash, hash)
                listOf(hash)
            }

        /** [change] returns people who must hear about it although no longer listed. */
        private suspend fun changeAsAdmin(
            groupId: String,
            change: suspend (GroupEntity, List<GroupMemberEntity>) -> List<String>,
        ) = withContext(Dispatchers.IO) {
            val me = me()
            val group = dao.group(groupId, me.identityHash) ?: return@withContext
            require(group.adminHash == me.destinationHash) { "Only the group admin can do that" }
            val former = change(group, dao.members(groupId, me.identityHash))
            val updated = group.copy(revision = group.revision + 1)
            dao.putGroup(updated)
            broadcastRoster(updated, former)
        }

        /** A member left, or the app was upgraded and the group has no signed roster yet. */
        private suspend fun rebroadcast(pending: GroupEntity) {
            val me = me()
            if (pending.identityHash != me.identityHash) return
            var group = dao.group(pending.groupId, me.identityHash) ?: return
            if (group.adminHash == me.destinationHash) {
                // A first signed roster needs a new revision, or members would ignore it.
                if (dao.roster(group.groupId, me.identityHash) == null) group = group.copy(revision = group.revision + 1)
                dao.putGroup(group)
                broadcastRoster(group)
            }
            dao.putGroup(group.copy(needsBroadcast = false))
        }

        /** The admin signs the member list and sends it to everyone. */
        private suspend fun broadcastRoster(group: GroupEntity, alsoTo: List<String> = emptyList()) {
            val me = me()
            val members = dao.members(group.groupId, group.identityHash)
            // The admin goes first: that entry's key is what the signature is checked against.
            val listed =
                listOf(GroupWire.Member(me.destinationHash, me.name, me.publicKey)) +
                    members.filter { it.memberHash != me.destinationHash }
                        .map { GroupWire.Member(it.memberHash, it.name, it.publicKey) }
            val contents =
                GroupWire.Envelope(
                    kind = GroupWire.Kind.ROSTER,
                    groupId = group.groupId,
                    name = group.name,
                    revision = group.revision,
                    members = listed,
                    relay =
                        group.relayMode.takeIf { it.isNotEmpty() && it != GroupRelay.NONE }
                            ?.let { GroupWire.Relay(it, group.relayServer, group.relayPhone) },
                    icon =
                        peerIcons.getIcon(group.groupId)
                            ?.let { GroupWire.Icon(it.iconName, it.foregroundColor, it.backgroundColor) },
                )
            val bytes = GroupWire.rosterBytes(contents)
            val signature = rnsLxmf.signAsSelf(GroupWire.signingInput(bytes)).getOrThrow()
            dao.putRoster(GroupRosterEntity(group.groupId, group.identityHash, group.revision, bytes, signature))
            val envelope = contents.copy(signed = GroupWire.Signed(bytes, signature))
            val targets = members.map { it.memberHash } + alsoTo
            val rowId = GroupWire.rowId(group.groupId, me.destinationHash, "roster-${group.revision}")
            fanOut(group, rowId, envelope, "[Group update: ${group.name}]", null, targets)
        }

        /** Send the signed roster to members who have been seen using an older one. */
        private suspend fun watchCatchups() {
            dao.observePendingCatchups().collectLatest { pending ->
                val next = pending.firstOrNull { it.identityHash == me().identityHash } ?: return@collectLatest
                delay((next.dueAt - System.currentTimeMillis()).coerceAtLeast(0))
                // Recorded before sending, so a failure cannot turn into a stream of retries.
                // Recording it changes what is observed, which must not cancel the send.
                withContext(NonCancellable) {
                    dao.putCatchup(next.copy(sentAt = System.currentTimeMillis()))
                    sendRosterTo(next)
                }
            }
        }

        private fun sendRosterTo(catchup: GroupCatchupEntity) {
            scope.launch {
                val group = dao.group(catchup.groupId, catchup.identityHash) ?: return@launch
                val roster = dao.roster(catchup.groupId, catchup.identityHash) ?: return@launch
                if (group.state != GroupRules.STATE_ACTIVE || roster.revision != group.revision) return@launch
                val envelope =
                    GroupWire.Envelope(
                        kind = GroupWire.Kind.ROSTER,
                        groupId = group.groupId,
                        revision = roster.revision,
                        signed = GroupWire.Signed(roster.bytes, roster.signature),
                    )
                val rowId = GroupWire.rowId(group.groupId, catchup.memberHash, "catchup-${roster.revision}-${newId()}")
                fanOut(group, rowId, envelope, "[Group update: ${group.name}]", null, listOf(catchup.memberHash))
            }
        }

        suspend fun accept(groupId: String) = respond(groupId, GroupWire.Kind.JOIN, GroupRules.STATE_ACTIVE)

        /** Also used to decline an invitation. */
        suspend fun leave(groupId: String) = respond(groupId, GroupWire.Kind.LEAVE, GroupRules.STATE_LEFT)

        private suspend fun respond(groupId: String, kind: GroupWire.Kind, state: String) =
            withContext(Dispatchers.IO) {
                val me = me()
                val group = dao.group(groupId, me.identityHash) ?: return@withContext
                val joinsRelay = kind == GroupWire.Kind.JOIN && group.relayMode != GroupRelay.NONE
                val updated = group.copy(state = state, useRelay = joinsRelay)
                if (joinsRelay) stopFollowingOtherRelays(updated)
                dao.putGroup(updated)
                val members = dao.members(groupId, me.identityHash)
                members.firstOrNull { it.memberHash == me.destinationHash }
                    ?.let { dao.putMember(it.copy(joined = kind == GroupWire.Kind.JOIN)) }
                val targets = members.map { it.memberHash }
                val rowId = GroupWire.rowId(groupId, me.destinationHash, "${kind.wire}-${newId()}")
                val envelope = GroupWire.Envelope(kind, groupId, revision = group.revision)
                val label = if (kind == GroupWire.Kind.JOIN) "joined" else "left"
                note(updated, "You $label ${group.name}.")
                fanOut(updated, rowId, envelope, "[${me.name} $label ${group.name}]", null, targets)
            }

        /** Store the message here, then send each member their own encrypted copy. */
        suspend fun send(groupId: String, text: String, attachment: GroupAttachment?) =
            withContext(Dispatchers.IO) {
                if (text.isBlank() && attachment == null) return@withContext
                require((attachment?.data?.size ?: 0) <= MAX_ATTACHMENT_BYTES) { "That attachment is too large" }
                val me = me()
                val group = dao.group(groupId, me.identityHash) ?: return@withContext
                require(group.state == GroupRules.STATE_ACTIVE) { "You are not in this group" }
                val messageId = newId()
                val rowId = GroupWire.rowId(groupId, me.destinationHash, messageId)
                val envelope = GroupWire.Envelope(GroupWire.Kind.MESSAGE, groupId, messageId, revision = group.revision)
                conversations.saveMessage(
                    peerHash = groupId,
                    peerName = group.name,
                    message =
                        Message(
                            id = rowId,
                            destinationHash = groupId,
                            content = text,
                            timestamp = System.currentTimeMillis(),
                            isFromMe = true,
                            status = GroupRules.PENDING,
                            fieldsJson = localFields(me.destinationHash, attachment),
                        ),
                )
                val targets = dao.members(groupId, me.identityHash).map { it.memberHash }
                fanOut(group, rowId, envelope, text, attachment, targets)
            }

        private suspend fun localFields(sender: String, attachment: GroupAttachment?): String {
            val built =
                attachment?.let {
                    buildFieldsJson(
                        imageData = it.data.takeIf { _ -> it.kind == GroupAttachment.IMAGE },
                        imageFormat = it.meta.takeIf { _ -> it.kind == GroupAttachment.IMAGE },
                        fileAttachments =
                            if (it.kind == GroupAttachment.FILE) {
                                listOf(
                                    network.columba.app.ui.util.FileAttachment(
                                        it.meta,
                                        it.data,
                                        "application/octet-stream",
                                        it.data.size,
                                    ),
                                )
                            } else {
                                emptyList()
                            },
                        voiceBytes = it.data.takeIf { _ -> it.kind == GroupAttachment.AUDIO },
                        voiceMode = it.meta.toIntOrNull(),
                    )
                }
            return (built?.let { JSONObject(it) } ?: JSONObject()).put(GroupInbound.SENDER_KEY, sender).toString()
        }

        suspend fun react(groupId: String, messageId: String, emoji: String) =
            withContext(Dispatchers.IO) {
                val me = me()
                val group = dao.group(groupId, me.identityHash) ?: return@withContext
                if (group.state != GroupRules.STATE_ACTIVE) return@withContext
                val row = conversations.getMessageById(messageId) ?: return@withContext
                val reactions = row.reactionsJson?.let { JSONObject(it) } ?: JSONObject()
                val mine = reactions.optJSONArray(emoji)
                val on = mine == null || (0 until mine.length()).none { mine.getString(it) == me.destinationHash }
                conversations.updateMessageReactions(
                    messageId,
                    GroupInbound.toggle(reactions, emoji, me.destinationHash, on),
                )
                val envelope =
                    GroupWire.Envelope(
                        GroupWire.Kind.REACTION,
                        groupId,
                        revision = group.revision,
                        target = messageId,
                        emoji = emoji,
                        reactionOn = on,
                    )
                val rowId = GroupWire.rowId(groupId, me.destinationHash, "react-${newId()}")
                val targets = dao.members(groupId, me.identityHash).map { it.memberHash }
                fanOut(group, rowId, envelope, "[Reaction $emoji]", null, targets)
            }

        /** Send again to whoever has not got [messageId] yet. */
        suspend fun resend(messageId: String) =
            withContext(Dispatchers.IO) {
                val me = me()
                dao.deliveries(messageId, me.identityHash)
                    .filter { it.status != GroupRules.DELIVERED }
                    .forEach { resendOne(it) }
            }

        private suspend fun resendFailed(memberHash: String) {
            val now = System.currentTimeMillis()
            dao.failedFor(memberHash)
                .filter { it.attempts < MAX_ATTEMPTS && now - it.lastAttempt > RETRY_GAP_MS }
                .take(RETRY_BATCH)
                .forEach { resendOne(it) }
        }

        private suspend fun resendOne(delivery: GroupDeliveryEntity) {
            if (delivery.identityHash != me().identityHash) return
            val item = dao.outbox(delivery.messageId, delivery.identityHash) ?: return
            if (System.currentTimeMillis() - item.createdAt > RESEND_WINDOW_MS) return
            val data = item.attachmentPath?.let { File(it) }?.takeIf { it.exists() }?.readBytes()
            val attachment = data?.let { GroupAttachment(item.attachmentKind.orEmpty(), item.attachmentMeta.orEmpty(), it) }
            val envelope = queued(item.envelope) ?: return
            sending.withLock {
                sendCopy(delivery.copy(attempts = delivery.attempts + 1), envelope, item.content, attachment)
            }
            refreshStatus(delivery.messageId, delivery.identityHash)
        }

        /** An outbox entry as bytes. Entries queued before 0.5.0 are JSON; old rosters are not sent again. */
        private fun queued(stored: String): ByteArray? =
            if (stored.startsWith("{")) {
                GroupWire.fromLegacy(stored)?.encode()
            } else {
                attemptCatching { Base64.getDecoder().decode(stored) }.getOrNull()
            }

        private suspend fun fanOut(
            group: GroupEntity,
            rowId: String,
            envelope: GroupWire.Envelope,
            content: String,
            attachment: GroupAttachment?,
            targets: List<String>,
        ) {
            val me = me()
            val encoded = envelope.encode()
            val stored = Base64.getEncoder().encodeToString(encoded)
            val path =
                attachment?.let {
                    val directory = File(context.filesDir, "group_outbox").apply { mkdirs() }
                    File(directory, rowId).apply { writeBytes(it.data) }.absolutePath
                }
            dao.putOutbox(
                GroupOutboxEntity(
                    rowId,
                    group.identityHash,
                    group.groupId,
                    stored,
                    content,
                    path,
                    attachment?.kind,
                    attachment?.meta,
                    System.currentTimeMillis(),
                ),
            )
            val deliveries =
                targets.distinct().filter { it != me.destinationHash }.map {
                    GroupDeliveryEntity(rowId, group.identityHash, it, "", GroupRules.PENDING, 1, System.currentTimeMillis())
                }
            deliveries.forEach { dao.putDelivery(it) }
            // One copy at a time: a LoRa link cannot take them all at once.
            sending.withLock { deliveries.forEach { sendCopy(it, encoded, content, attachment) } }
            refreshStatus(rowId, group.identityHash)
        }

        private suspend fun sendCopy(
            delivery: GroupDeliveryEntity,
            envelope: ByteArray,
            content: String,
            attachment: GroupAttachment?,
        ) {
            val now = System.currentTimeMillis()
            val isText = attemptCatching { GroupWire.parse(envelope)?.kind == GroupWire.Kind.MESSAGE }.getOrDefault(false)
            var overLink = false
            val result =
                attemptCatching {
                    val source = rnsLxmf.getLxmfIdentity().getOrThrow()
                    introduce(delivery.memberHash)
                    val fields =
                        mutableMapOf<Int, Any>(
                            GroupWire.FIELD_CUSTOM_TYPE to GroupWire.TYPE_GROUP,
                            GroupWire.FIELD_CUSTOM_DATA to envelope,
                        )
                    if (attachment?.kind == GroupAttachment.AUDIO) {
                        fields[LxmfFields.FIELD_AUDIO] = listOf(attachment.meta.toInt(), attachment.data)
                    }
                    val icon = me().icon
                    val method =
                        GroupAirtime.methodFor(
                            isText = isText,
                            hasAttachment = attachment != null,
                            size = GroupAirtime.contentSize(content, envelope, GroupWire.TYPE_GROUP, icon),
                            packetsAreRetried = !BuildConfig.FLAVOR.contains("kotlinBackend", ignoreCase = true),
                            linked = delivery.memberHash in linked,
                        )
                    overLink = method == DeliveryMethod.DIRECT
                    rnsLxmf.sendLxmfMessageWithMethod(
                        destinationHash = HexCodec.decodeStrict(delivery.memberHash),
                        content = content,
                        sourceIdentity = source,
                        deliveryMethod = method,
                        tryPropagationOnFail = true,
                        imageData = attachment?.data.takeIf { attachment?.kind == GroupAttachment.IMAGE },
                        imageFormat = attachment?.meta.takeIf { attachment?.kind == GroupAttachment.IMAGE },
                        fileAttachments =
                            attachment?.takeIf { it.kind == GroupAttachment.FILE }?.let { listOf(it.meta to it.data) },
                        iconAppearance = icon,
                        extraFields = fields,
                    ).getOrThrow()
                }
            val hash = result.getOrNull()?.let { HexCodec.encode(it.messageHash) }.orEmpty()
            val status =
                if (result.isFailure) GroupRules.FAILED else earlyStatus.remove(hash) ?: GroupRules.PENDING
            result.exceptionOrNull()?.let { Log.w(TAG, "Could not send a group copy", it) }
            val sent = delivery.copy(lxmfHash = hash, status = status, lastAttempt = now)
            dao.putDelivery(sent)
            if (overLink && hash.isNotEmpty()) {
                if (status == GroupRules.DELIVERED) linked.add(delivery.memberHash) else linkSends[hash] = delivery.memberHash
            }
            noteDelivered(sent)
        }

        /** Only a confirmation from the member's own phone counts, not the message holder. */
        private suspend fun noteDelivered(delivery: GroupDeliveryEntity) {
            if (delivery.status != GroupRules.DELIVERED) return
            val groupId = dao.outbox(delivery.messageId, delivery.identityHash)?.groupId ?: return
            dao.putMemberDelivery(
                GroupMemberDeliveryEntity(groupId, delivery.identityHash, delivery.memberHash, System.currentTimeMillis()),
            )
        }

        /** Hops to each member, null where the network has no route. */
        suspend fun hopsTo(memberHashes: List<String>): Map<String, Int?> =
            withContext(Dispatchers.IO) {
                memberHashes.associateWith { hash ->
                    attemptCatching { GroupAirtime.knownHops(rnsCore.getHopCount(HexCodec.decodeStrict(hash))) }.getOrNull()
                }
            }

        /** How many members a send would reach over LoRa, for certain and possibly. */
        suspend fun loraMembers(groupId: String): Pair<Int, Int> =
            withContext(Dispatchers.IO) {
                val me = me()
                val radios =
                    interfaces.enabledInterfaces.first().filterIsInstance<InterfaceConfig.RNode>().map { it.name }
                val routes =
                    dao.members(groupId, me.identityHash)
                        .filter { it.memberHash != me.destinationHash }
                        .map {
                            val destination = HexCodec.decodeStrict(it.memberHash)
                            val nextHop = attemptCatching { rnsCore.getNextHopInterfaceName(destination) }.getOrNull()
                            val hops = attemptCatching { rnsCore.getHopCount(destination) }.getOrNull()
                            GroupAirtime.loraFor(nextHop, hops, radios)
                        }
                routes.count { it == GroupAirtime.LoRa.YES } to routes.count { it == GroupAirtime.LoRa.POSSIBLE }
            }

        /** Location updates go straight to each member, so their keys must be known first. */
        suspend fun prepareMembers(memberHashes: List<String>) =
            withContext(Dispatchers.IO) { memberHashes.forEach { attemptCatching { introduce(it) } } }

        /** Members need not know each other, so give the network stack the key from the roster. */
        private suspend fun introduce(memberHash: String) {
            val destination = HexCodec.decodeStrict(memberHash)
            if (rnsCore.recallIdentity(destination) != null) return
            val key = dao.allMembers().firstOrNull { it.memberHash == memberHash && it.publicKey.isNotEmpty() } ?: return
            rnsCore.restoreAnnounceIdentities(listOf(memberHash to HexCodec.decodeStrict(key.publicKey))).getOrThrow()
            rnsCore.requestPath(destination)
        }

        private suspend fun onDelivery(update: DeliveryStatusUpdate) {
            val status =
                when (update.status) {
                    DeliveryStatus.DELIVERED -> GroupRules.DELIVERED
                    DeliveryStatus.PROPAGATED -> GroupRules.PROPAGATED
                    DeliveryStatus.FAILED -> GroupRules.FAILED
                    DeliveryStatus.PENDING, DeliveryStatus.RETRYING_PROPAGATED -> return
                }
            val overLink = linkSends.remove(update.messageHash)
            if (status == GroupRules.DELIVERED) overLink?.let { linked.add(it) }
            val delivery = dao.deliveryByHash(update.messageHash)
            if (delivery == null) {
                if (earlyStatus.size > MAX_EARLY_STATUS) earlyStatus.clear()
                earlyStatus[update.messageHash] = status
                return
            }
            dao.putDelivery(delivery.copy(status = status))
            noteDelivered(delivery.copy(status = status))
            refreshStatus(delivery.messageId, delivery.identityHash)
        }

        private suspend fun refreshStatus(messageId: String, identityHash: String) {
            if (me().identityHash != identityHash) return
            val row = conversations.getMessageById(messageId) ?: return
            if (!row.isFromMe) return
            val statuses = dao.deliveries(messageId, identityHash).map { it.status }
            conversations.updateMessageStatus(messageId, GroupRules.overallStatus(statuses))
        }

        private suspend fun note(group: GroupEntity, text: String) {
            conversations.saveMessage(
                peerHash = group.groupId,
                peerName = group.name,
                message =
                    Message(
                        id = GroupWire.rowId(group.groupId, "local", newId()),
                        destinationHash = group.groupId,
                        content = text,
                        timestamp = System.currentTimeMillis(),
                        isFromMe = true,
                        status = GroupRules.DELIVERED,
                    ),
            )
        }

        /** After a restart the network stack needs members' keys before it can send or verify. */
        private suspend fun restoreMemberKeys() {
            attemptCatching {
                delay(RESTART_DELAY_MS)
                val keys =
                    dao.allMembers()
                        .filter { it.publicKey.isNotEmpty() }
                        .distinctBy { it.memberHash }
                        .map { it.memberHash to HexCodec.decodeStrict(it.publicKey) }
                if (keys.isNotEmpty()) rnsCore.restoreAnnounceIdentities(keys).getOrThrow()
            }.onFailure { Log.w(TAG, "Could not restore member keys", it) }
        }

        suspend fun publicKeyFor(hash: String): String {
            val key =
                conversations.getPeerPublicKey(hash)
                    ?: contacts.getContact(hash)?.publicKey
                    ?: rnsCore.recallIdentity(HexCodec.decodeStrict(hash))?.publicKey
            return key?.let { HexCodec.encode(it) }.orEmpty()
        }

        private fun memberEntity(
            groupId: String,
            identityHash: String,
            hash: String,
            name: String,
            publicKey: String,
            joined: Boolean,
        ) = GroupMemberEntity(groupId, identityHash, hash, GroupWire.cleanName(name), publicKey, joined)

        data class Me(
            val identityHash: String,
            val destinationHash: String,
            val name: String,
            val publicKey: String,
            val icon: IconAppearance?,
        )

        suspend fun me(): Me {
            val active = identities.getActiveIdentitySync() ?: error("No identity yet")
            val iconName = active.iconName
            val foreground = active.iconForegroundColor
            val background = active.iconBackgroundColor
            val icon =
                if (iconName != null && foreground != null && background != null) {
                    IconAppearance(iconName, foreground, background)
                } else {
                    null
                }
            val key = rnsLxmf.getLxmfIdentity().getOrNull()?.publicKey
            return Me(
                active.identityHash,
                active.destinationHash,
                active.displayName,
                key?.let { HexCodec.encode(it) }.orEmpty(),
                icon,
            )
        }

        /** People who can be picked. Message relays can be contacts too, but are not people. */
        suspend fun contactList(): List<EnrichedContact> {
            val relays = dao.observeGroups().first().flatMap { listOf(it.relayServer, it.relayPhone) }.toSet()
            return contacts.getEnrichedContacts().first().filterNot {
                it.isMyRelay || it.nodeType == "PROPAGATION_NODE" || it.destinationHash in relays
            }
        }

        /** The relay this phone uses now, to offer as the server relay. */
        suspend fun currentRelay(): String? = rnsLxmf.getOutboundPropagationNode().getOrNull()

        private fun newId(): String = UUID.randomUUID().toString().replace("-", "")

        companion object {
            private const val TAG = "GroupService"
            private const val RESTART_DELAY_MS = 5_000L
            private const val RETRY_GAP_MS = 5 * 60_000L
            private const val RESEND_WINDOW_MS = 7 * 24 * 60 * 60_000L
            private const val MAX_ATTEMPTS = 5
            private const val RELAY_RETRY_MS = 30_000L
            private const val RELAY_CHECK_MS = 60_000L
            private const val RELAY_REFRESH_MS = 10 * 60_000L
            private const val RETRY_BATCH = 5
            private const val MAX_EARLY_STATUS = 200
            const val MAX_ATTACHMENT_BYTES = 1024 * 1024
        }
    }
