package network.columba.app.rns.host.groups

import android.util.Log
import androidx.room.withTransaction
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.PeerIconEntity
import network.columba.app.data.groups.GroupCatchupEntity
import network.columba.app.data.groups.GroupRosterEntity
import network.columba.app.data.groups.GroupEntity
import network.columba.app.data.groups.GroupMemberEntity
import network.columba.app.data.groups.GroupRules
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.data.groups.TeamInboxEntity
import network.columba.app.data.groups.TeamMemberEntity
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.Message
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.domain.util.HexCodec
import network.columba.app.domain.util.attemptCatching
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.host.persistence.LxmfSignatureVerifier
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/**
 * Handles every incoming LXMF message carrying a Columba Teams tag. Both the
 * service process and the app process call it, so each step is safe to repeat.
 */
class GroupInbound(
    private val database: ColumbaDatabase,
    private val groups: GroupsDatabase,
    private val conversations: ConversationRepository,
) {
    sealed interface Result {
        /** Not ours: carry on with normal message handling. */
        data object NotTagged : Result

        /** Ours and finished with, nothing to notify. */
        data object Consumed : Result

        /** A new chat row the user should be told about. */
        data class Stored(
            val identityHash: String,
            val messageId: String,
            val groupId: String,
            val groupName: String,
            val preview: String,
        ) : Result
    }

    private data class Incoming(
        val message: ReceivedMessage,
        val sender: String,
        val me: String,
        val identityHash: String,
    )

    suspend fun handle(message: ReceivedMessage): Result {
        val (type, data) = GroupWire.tag(message.fieldsJson) ?: return Result.NotTagged
        val me = HexCodec.encode(message.destinationHash)
        val identity = database.localIdentityDao().getIdentityByDestinationHash(me) ?: return Result.Consumed
        val sender = HexCodec.encode(message.sourceHash)
        val incoming = Incoming(message, sender, me, identity.identityHash)
        if (database.blockedPeerDao().isBlocked(sender, identity.identityHash)) return Result.Consumed
        if (!isAuthentic(incoming)) {
            Log.w(TAG, "Dropped tagged message with unverified signature")
            return Result.Consumed
        }
        return when (type) {
            GroupWire.TYPE_TEAM -> team(incoming, data)
            GroupWire.TYPE_GROUP_V1 -> needsUpdate(incoming, data)
            else -> group(incoming, data)
        }
    }

    /** Someone is still on the format before 0.5.0. Say so, at most once a day. */
    private suspend fun needsUpdate(incoming: Incoming, data: String): Result {
        val id = attemptCatching { JSONObject(data).getString("g") }.getOrNull() ?: return Result.Consumed
        val dao = groups.dao()
        val group = dao.group(id, incoming.identityHash)
        val member = dao.members(id, incoming.identityHash).firstOrNull { it.memberHash == incoming.sender }
        val day = System.currentTimeMillis() / DAY_MS
        if (group != null) {
            if (member == null || group.state != GroupRules.STATE_ACTIVE) return Result.Consumed
            val who = member.name.ifEmpty { incoming.sender.take(8) }
            val text = "$who needs updating: they are on an older Columba Teams, so what they send to this group is not shown."
            val rowId = GroupWire.rowId(id, incoming.sender, "old-$day")
            if (database.messageDao().messageExists(rowId, incoming.identityHash)) return Result.Consumed
            save(incoming, id, group.name, rowId, text, incoming.message.timestamp, null)
            return Result.Stored(incoming.identityHash, rowId, id, group.name, text)
        }
        if (!database.contactDao().contactExists(incoming.sender, incoming.identityHash)) return Result.Consumed
        val name =
            database.conversationDao().getConversation(incoming.sender, incoming.identityHash)?.peerName
                ?: incoming.sender.take(8)
        val text = "$name sent group traffic from an older Columba Teams. They need to update before you can share a group."
        val rowId = GroupWire.rowId(incoming.sender, incoming.sender, "old-$day")
        if (database.messageDao().messageExists(rowId, incoming.identityHash)) return Result.Consumed
        save(incoming, incoming.sender, name, rowId, text, incoming.message.timestamp, null)
        return Result.Stored(incoming.identityHash, rowId, incoming.sender, name, text)
    }

    /** The source address of an LXMF message means nothing without a good signature. */
    private suspend fun isAuthentic(incoming: Incoming): Boolean {
        val message = incoming.message
        if (message.signatureStatus == SignatureStatus.VERIFIED) return true
        if (message.signatureStatus != SignatureStatus.SOURCE_UNKNOWN) return false
        val evidence = message.signatureEvidence ?: return false
        val known =
            groups.dao().allMembers().firstOrNull { it.memberHash == incoming.sender && it.publicKey.isNotEmpty() }
                ?: return false
        return LxmfSignatureVerifier.verify(
            evidence,
            message.messageHash,
            incoming.sender,
            incoming.me,
            HexCodec.decodeStrict(known.publicKey),
        ) == SignatureStatus.VERIFIED
    }

    private suspend fun group(incoming: Incoming, data: String): Result {
        val envelope = GroupWire.parse(data) ?: return Result.Consumed
        if (envelope.kind == GroupWire.Kind.ROSTER && !signedByItsAdmin(envelope)) {
            Log.w(TAG, "Dropped a roster with a bad signature")
            return Result.Consumed
        }
        val dao = groups.dao()
        val existing = dao.group(envelope.groupId, incoming.identityHash)
        if (existing == null && isSomeonesAddress(envelope, incoming)) {
            Log.w(TAG, "Dropped a group whose id is already an address")
            return Result.Consumed
        }
        val members = dao.members(envelope.groupId, incoming.identityHash)
        val known =
            existing?.let { group ->
                GroupRules.Known(group.state, group.adminHash, group.revision, members.map { it.memberHash }.toSet())
            }
        val isContact = database.contactDao().contactExists(incoming.sender, incoming.identityHash)
        noteRevision(incoming, envelope, existing, members)
        return when (val decision = GroupRules.decide(envelope, incoming.sender, incoming.me, known, isContact)) {
            GroupRules.Decision.Invite -> saveRoster(incoming, envelope, GroupRules.STATE_INVITED, members)
            GroupRules.Decision.Update -> saveRoster(incoming, envelope, checkNotNull(existing).state, members)
            GroupRules.Decision.Removed -> {
                keepRoster(incoming, envelope)
                removed(incoming, checkNotNull(existing), envelope)
            }
            GroupRules.Decision.Deliver -> deliver(incoming, envelope, checkNotNull(existing), members)
            is GroupRules.Decision.Ignore -> {
                Log.d(TAG, "Ignored group traffic: ${decision.reason}")
                Result.Consumed
            }
        }
    }

    /** The signature covers the roster bytes exactly as they arrived. */
    private fun signedByItsAdmin(envelope: GroupWire.Envelope): Boolean {
        val signed = envelope.signed ?: return false
        val key = envelope.members.firstOrNull()?.publicKey ?: return false
        return LxmfSignatureVerifier.signedBy(
            GroupWire.unhex(key),
            GroupWire.signingInput(signed.bytes),
            signed.signature,
        )
    }

    /**
     * A current member who shows an older revision has missed a change. Queue
     * the signed roster for them, at most once per revision every few hours.
     * Members other than the admin wait first, so the admin can get there.
     */
    private suspend fun noteRevision(
        incoming: Incoming,
        envelope: GroupWire.Envelope,
        group: GroupEntity?,
        members: List<GroupMemberEntity>,
    ) {
        if (group == null || group.state != GroupRules.STATE_ACTIVE) return
        if (envelope.kind == GroupWire.Kind.ROSTER || envelope.kind == GroupWire.Kind.LEAVE) return
        if (members.none { it.memberHash == incoming.sender }) return
        val dao = groups.dao()
        if (envelope.revision >= group.revision) {
            dao.cancelCatchup(group.groupId, incoming.identityHash, incoming.sender)
            return
        }
        if (dao.roster(group.groupId, incoming.identityHash)?.revision != group.revision) return
        val now = System.currentTimeMillis()
        val last = dao.catchup(group.groupId, incoming.identityHash, incoming.sender)
        if (last != null && last.revision == group.revision && (last.sentAt == 0L || now - last.sentAt < CATCHUP_GAP_MS)) {
            return
        }
        val wait = if (group.adminHash == incoming.me) 0L else CATCHUP_WAIT_MS + Random.nextLong(CATCHUP_JITTER_MS)
        dao.putCatchup(
            GroupCatchupEntity(group.groupId, incoming.identityHash, incoming.sender, group.revision, now + wait),
        )
    }

    /**
     * A group id shares the chat list with people's addresses. An invite that
     * reuses one would take over that person's chat, so it is refused.
     */
    private suspend fun isSomeonesAddress(envelope: GroupWire.Envelope, incoming: Incoming): Boolean {
        val id = envelope.groupId
        return id == incoming.me ||
            id == incoming.sender ||
            envelope.members.any { it.hash == id } ||
            database.contactDao().contactExists(id, incoming.identityHash) ||
            database.conversationDao().getConversation(id, incoming.identityHash) != null ||
            database.announceDao().getAnnounce(id) != null
    }

    private suspend fun saveRoster(
        incoming: Incoming,
        envelope: GroupWire.Envelope,
        state: String,
        before: List<GroupMemberEntity>,
    ): Result {
        val dao = groups.dao()
        val name = envelope.name ?: "Group"
        val old = dao.group(envelope.groupId, incoming.identityHash)
        val oldName = old?.name
        // The admin signed it, though another member may have passed it on.
        val admin = envelope.members.first()
        val joined = before.filter { it.joined }.map { it.memberHash }.toSet() + admin.hash + incoming.sender
        groups.withTransaction {
            dao.putGroup(
                GroupEntity(
                    envelope.groupId,
                    incoming.identityHash,
                    name,
                    admin.hash,
                    envelope.revision,
                    state,
                    relayMode = envelope.relay?.mode.orEmpty(),
                    relayServer = envelope.relay?.server.orEmpty(),
                    relayPhone = envelope.relay?.phone.orEmpty(),
                    useRelay = old?.useRelay == true,
                ),
            )
            dao.clearMembers(envelope.groupId, incoming.identityHash)
            envelope.members.forEach { member ->
                dao.putMember(
                    GroupMemberEntity(
                        groupId = envelope.groupId,
                        identityHash = incoming.identityHash,
                        memberHash = member.hash,
                        name = member.name,
                        publicKey = member.publicKey,
                        joined = member.hash in joined,
                    ),
                )
            }
        }
        keepRoster(incoming, envelope)
        saveIcon(envelope)
        val adminName = admin.name.ifEmpty { "A contact" }
        if (state != GroupRules.STATE_INVITED) {
            // The note is also what renames the chat in the list.
            if (oldName == null || oldName == name) return Result.Consumed
            return note(incoming, envelope, name, "$adminName renamed the group to $name.")
        }
        return note(incoming, envelope, name, "$adminName invited you to $name. Open the group to accept or decline.")
    }

    private suspend fun saveIcon(envelope: GroupWire.Envelope) {
        val icon = envelope.icon
        if (icon == null) {
            database.peerIconDao().deleteIcon(envelope.groupId)
        } else {
            database.peerIconDao().upsertIcon(
                PeerIconEntity(envelope.groupId, icon.name, icon.foreground, icon.background, System.currentTimeMillis()),
            )
        }
    }

    private suspend fun keepRoster(incoming: Incoming, envelope: GroupWire.Envelope) {
        val signed = checkNotNull(envelope.signed)
        groups.dao().putRoster(
            GroupRosterEntity(envelope.groupId, incoming.identityHash, envelope.revision, signed.bytes, signed.signature),
        )
    }

    private suspend fun removed(incoming: Incoming, group: GroupEntity, envelope: GroupWire.Envelope): Result {
        groups.dao().putGroup(group.copy(state = GroupRules.STATE_REMOVED, revision = envelope.revision))
        return note(incoming, envelope, group.name, "You were removed from ${group.name}.")
    }

    private suspend fun deliver(
        incoming: Incoming,
        envelope: GroupWire.Envelope,
        group: GroupEntity,
        members: List<GroupMemberEntity>,
    ): Result {
        val dao = groups.dao()
        val sender = members.first { it.memberHash == incoming.sender }
        return when (envelope.kind) {
            GroupWire.Kind.MESSAGE -> store(incoming, envelope, group)
            GroupWire.Kind.REACTION -> {
                react(incoming, envelope)
                Result.Consumed
            }
            GroupWire.Kind.JOIN -> {
                dao.putMember(sender.copy(joined = true))
                Result.Consumed
            }
            GroupWire.Kind.LEAVE -> {
                dao.removeMember(group.groupId, incoming.identityHash, incoming.sender)
                if (group.adminHash == incoming.me) {
                    dao.putGroup(group.copy(revision = group.revision + 1, needsBroadcast = true))
                }
                Result.Consumed
            }
            GroupWire.Kind.ROSTER -> Result.Consumed
        }
    }

    private suspend fun store(incoming: Incoming, envelope: GroupWire.Envelope, group: GroupEntity): Result {
        val rowId = GroupWire.rowId(group.groupId, incoming.sender, checkNotNull(envelope.messageId))
        if (database.messageDao().messageExists(rowId, incoming.identityHash)) return Result.Consumed
        val fields = keptFields(incoming.message.fieldsJson, incoming.sender)
        val prepared = conversations.extractLargeAttachments(rowId, fields)
        val content = incoming.message.content
        save(incoming, group.groupId, group.name, rowId, content, incoming.message.timestamp, prepared)
        val sender =
            groups.dao().members(group.groupId, incoming.identityHash)
                .firstOrNull { it.memberHash == incoming.sender }
                ?.name
                .orEmpty()
                .ifEmpty { incoming.sender.take(8) }
        return Result.Stored(incoming.identityHash, rowId, group.groupId, group.name, preview(sender, content, fields))
    }

    /** A notification has to say who wrote, and something even when there are no words. */
    private fun preview(sender: String, content: String, fields: String): String {
        val kept = JSONObject(fields)
        val body =
            content.ifBlank {
                when {
                    kept.has("7") -> "Voice message"
                    kept.has("6") -> "Picture"
                    kept.has("5") -> "File"
                    else -> ""
                }
            }
        return "$sender: $body"
    }

    /** Keep attachments only, and record who in the group sent this. */
    private fun keptFields(fieldsJson: String?, sender: String): String {
        val source = fieldsJson?.let { JSONObject(it) } ?: JSONObject()
        val kept = JSONObject().put(SENDER_KEY, sender)
        listOf("5", "6", "7").forEach { key -> source.opt(key)?.let { kept.put(key, it) } }
        return kept.toString()
    }

    private suspend fun react(incoming: Incoming, envelope: GroupWire.Envelope) {
        val target = checkNotNull(envelope.target)
        val dao = database.messageDao()
        database.withTransaction {
            val row = dao.getMessageById(target, incoming.identityHash) ?: return@withTransaction
            if (row.conversationHash != envelope.groupId) return@withTransaction
            val reactions = row.reactionsJson?.let { JSONObject(it) } ?: JSONObject()
            val updated = toggle(reactions, checkNotNull(envelope.emoji), incoming.sender, envelope.reactionOn)
            dao.updateMessageReactionsJson(target, incoming.identityHash, updated)
        }
    }

    private suspend fun note(
        incoming: Incoming,
        envelope: GroupWire.Envelope,
        groupName: String,
        text: String,
    ): Result {
        val rowId = GroupWire.rowId(envelope.groupId, incoming.sender, "note-${envelope.revision}")
        if (database.messageDao().messageExists(rowId, incoming.identityHash)) return Result.Consumed
        save(incoming, envelope.groupId, groupName, rowId, text, incoming.message.timestamp, null)
        return Result.Stored(incoming.identityHash, rowId, envelope.groupId, groupName, text)
    }

    private suspend fun save(
        incoming: Incoming,
        groupId: String,
        groupName: String,
        rowId: String,
        content: String,
        timestamp: Long,
        fieldsJson: String?,
    ) {
        conversations.saveMessage(
            peerHash = groupId,
            peerName = groupName,
            message =
                Message(
                    id = rowId,
                    destinationHash = groupId,
                    content = content,
                    timestamp = timestamp,
                    isFromMe = false,
                    status = "delivered",
                    fieldsJson = fieldsJson,
                    deliveryMethod = incoming.message.deliveryMethod,
                    receivedHopCount = incoming.message.receivedHopCount,
                    receivedInterface = incoming.message.receivedInterface,
                    receivedRssi = incoming.message.receivedRssi,
                    receivedSnr = incoming.message.receivedSnr,
                    receivedAt = System.currentTimeMillis(),
                    signatureStatus = SignatureStatus.VERIFIED,
                ),
            peerPublicKey = null,
            localIdentityHash = incoming.identityHash,
            attachmentsPrepared = true,
        )
    }

    private suspend fun team(incoming: Incoming, data: String): Result {
        val body = attemptCatching { JSONObject(data) }.getOrNull() ?: return Result.Consumed
        val dao = groups.dao()
        val profile = dao.profile() ?: return Result.Consumed
        val key = incoming.message.publicKey?.let { HexCodec.encode(it) }.orEmpty()
        when (body.optString("k")) {
            "config", "control", "ask" -> {
                val sequence = body.optLong("seq")
                val fromAdmin = profile.mode == "member" && profile.adminHash == incoming.sender
                if (fromAdmin && sequence > profile.lastSequence) dao.putTeamInbox(TeamInboxEntity(sequence, data))
            }
            "state" ->
                if (profile.mode == "admin" && data.length <= MAX_REPORT) {
                    // Only from someone the admin accepted.
                    dao.teamMember(incoming.sender)?.takeIf { it.confirmed }?.let {
                        dao.putTeamMember(
                            it.copy(state = data, appliedSequence = body.optLong("seq"), updatedAt = System.currentTimeMillis()),
                        )
                    }
                }
            "enrol" ->
                if (profile.mode == "admin" && dao.pendingTeamRequests() < MAX_PENDING_REQUESTS) {
                    val old = dao.teamMember(incoming.sender)
                    dao.putTeamMember(
                        TeamMemberEntity(
                            memberHash = incoming.sender,
                            name = GroupWire.cleanName(body.optString("name")).ifEmpty { incoming.sender.take(8) },
                            publicKey = key.ifEmpty { old?.publicKey.orEmpty() },
                            confirmed = old?.confirmed == true,
                            updatedAt = System.currentTimeMillis(),
                            state = old?.state.orEmpty(),
                        ),
                    )
                }
            "ack" ->
                dao.teamMember(incoming.sender)?.let {
                    dao.putTeamMember(it.copy(appliedSequence = body.optLong("seq"), updatedAt = System.currentTimeMillis()))
                }
            "leave" -> if (profile.mode == "admin") dao.removeTeamMember(incoming.sender)
        }
        return Result.Consumed
    }

    companion object {
        private const val TAG = "GroupInbound"
        private const val MAX_PENDING_REQUESTS = 20
        private const val MAX_REPORT = 30_000
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val CATCHUP_GAP_MS = 6 * 60 * 60 * 1000L
        private const val CATCHUP_WAIT_MS = 2 * 60 * 1000L
        private const val CATCHUP_JITTER_MS = 8 * 60 * 1000L

        /** Key inside a stored message's fields holding the sender's address. */
        const val SENDER_KEY = "gs"

        fun toggle(reactions: JSONObject, emoji: String, sender: String, on: Boolean): String? {
            val current = reactions.optJSONArray(emoji) ?: JSONArray()
            val senders = (0 until current.length()).map { current.getString(it) }.toMutableSet()
            if (on) senders.add(sender) else senders.remove(sender)
            if (senders.isEmpty()) reactions.remove(emoji) else reactions.put(emoji, JSONArray(senders.toList()))
            return reactions.takeIf { it.length() > 0 }?.toString()
        }
    }
}
