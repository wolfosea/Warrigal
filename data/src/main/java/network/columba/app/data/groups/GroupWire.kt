package network.columba.app.data.groups

import org.json.JSONException
import org.json.JSONObject
import org.msgpack.core.MessagePack
import org.msgpack.core.MessagePacker
import org.msgpack.core.MessageUnpacker
import org.msgpack.value.ValueType
import java.security.MessageDigest

/**
 * Wire format for Columba Teams groups, `columba.group/2`. A group message is an
 * ordinary end to end encrypted LXMF message sent separately to every member,
 * with msgpack in the LXMF custom fields. See docs/GROUP_PROTOCOL.md.
 */
@Suppress("TooManyFunctions")
object GroupWire {
    const val FIELD_CUSTOM_TYPE = 0xFB
    const val FIELD_CUSTOM_DATA = 0xFC
    const val TYPE_GROUP = "columba.group/2"

    /** The JSON format before 0.5.0. Only recognised, to say who needs updating. */
    const val TYPE_GROUP_V1 = "columba.group/1"
    const val TYPE_TEAM = "columba.team/1"

    const val MAX_MEMBERS = 50
    const val AIRTIME_WARNING_MEMBERS = 10
    const val MAX_NAME_LENGTH = 40
    const val MAX_DATA_BYTES = 32_000
    const val SIGNATURE_BYTES = 64
    const val PUBLIC_KEY_BYTES = 64
    private const val MAX_NAME_BYTES = 200
    private const val MAX_EMOJI_LENGTH = 16
    private const val ID_BYTES = 16
    private const val TARGET_BYTES = 32
    private const val HASH_LENGTH = 32
    private const val NAME_HASH_BYTES = 10
    private const val COLOUR_BYTES = 3

    /** Signed in front of the roster bytes, so the signature means nothing anywhere else. */
    private val ROSTER_PURPOSE = "columba.group/2 roster\u0000".toByteArray(Charsets.UTF_8)

    private val ICON_NAME = Regex("[a-z0-9-]{1,64}")
    private val COLOUR = Regex("[0-9A-Fa-f]{6}")

    // Envelope keys.
    private const val KIND = 0
    private const val GROUP = 1
    private const val REVISION = 2
    private const val MESSAGE_ID = 3
    private const val TARGET = 4
    private const val EMOJI = 5
    private const val REACTION_OFF = 6
    private const val ROSTER_BYTES = 7
    private const val SIGNATURE = 8

    // Roster keys.
    private const val R_GROUP = 1
    private const val R_REVISION = 2
    private const val R_NAME = 3
    private const val R_MEMBERS = 4
    private const val R_ICON = 5
    private const val R_RELAY = 6

    /** A normal message has no kind on the wire. */
    enum class Kind(val wire: Int, val label: String) {
        MESSAGE(0, "msg"),
        ROSTER(1, "roster"),
        JOIN(2, "join"),
        LEAVE(3, "leave"),
        REACTION(4, "react"),
    }

    /** [publicKey] is empty when only the address is known. Both are lower case hex. */
    data class Member(val hash: String, val name: String, val publicKey: String)

    /** A group's picture: an icon name and two RGB hex colours. */
    data class Icon(val name: String, val foreground: String, val background: String)

    /** The group's relay: a [GroupRelay] mode and the node hashes it needs. */
    data class Relay(val mode: String, val server: String = "", val phone: String = "")

    /** A roster exactly as the admin signed it, so it can be passed on unchanged. */
    class Signed(val bytes: ByteArray, val signature: ByteArray) {
        override fun equals(other: Any?) =
            other is Signed && bytes.contentEquals(other.bytes) && signature.contentEquals(other.signature)

        override fun hashCode() = 31 * bytes.contentHashCode() + signature.contentHashCode()
    }

    /**
     * For [Kind.ROSTER], [name], [members], [icon] and [relay] are read out of
     * [signed], and the first member is the admin. Check the signature against
     * that member's key before believing any of it.
     */
    data class Envelope(
        val kind: Kind,
        val groupId: String,
        val messageId: String? = null,
        val name: String? = null,
        val revision: Int = 0,
        val members: List<Member> = emptyList(),
        val target: String? = null,
        val emoji: String? = null,
        val reactionOn: Boolean = true,
        val icon: Icon? = null,
        val relay: Relay? = null,
        val signed: Signed? = null,
    ) {
        fun encode(): ByteArray {
            if (kind == Kind.ROSTER) {
                val roster = requireNotNull(signed) { "A roster has to be signed" }
                return pack {
                    packMapHeader(3)
                    packInt(KIND).packInt(kind.wire)
                    packInt(ROSTER_BYTES).bytes(roster.bytes)
                    packInt(SIGNATURE).bytes(roster.signature)
                }
            }
            val entries = mutableListOf<Pair<Int, MessagePacker.() -> Unit>>()
            if (kind != Kind.MESSAGE) entries += KIND to { packInt(kind.wire) }
            entries += GROUP to { bytes(unhex(groupId)) }
            entries += REVISION to { packInt(revision) }
            messageId?.let { entries += MESSAGE_ID to { bytes(unhex(it)) } }
            target?.let { entries += TARGET to { bytes(unhex(it)) } }
            emoji?.let { entries += EMOJI to { packString(it) } }
            if (!reactionOn) entries += REACTION_OFF to { packBoolean(true) }
            return pack {
                packMapHeader(entries.size)
                entries.forEach { (key, value) ->
                    packInt(key)
                    value()
                }
            }
        }

        fun toFields(): Map<Int, Any> = mapOf(FIELD_CUSTOM_TYPE to TYPE_GROUP, FIELD_CUSTOM_DATA to encode())
    }

    /** The bytes the admin signs and members verify. */
    fun signingInput(rosterBytes: ByteArray): ByteArray = ROSTER_PURPOSE + rosterBytes

    /** The roster bytes for [envelope], whose first member must be the admin, with a key. */
    fun rosterBytes(envelope: Envelope): ByteArray {
        require(envelope.members.firstOrNull()?.publicKey?.length == PUBLIC_KEY_BYTES * 2) { "The admin's key is needed" }
        val entries = mutableListOf<Pair<Int, MessagePacker.() -> Unit>>()
        entries += R_GROUP to { bytes(unhex(envelope.groupId)) }
        entries += R_REVISION to { packInt(envelope.revision) }
        entries += R_NAME to { packString(envelope.name.orEmpty()) }
        entries +=
            R_MEMBERS to {
                packArrayHeader(envelope.members.size)
                envelope.members.forEach { member ->
                    packArrayHeader(2)
                    // The key or the address, never both: the address follows from the key.
                    bytes(unhex(member.publicKey.ifEmpty { member.hash }))
                    packString(member.name)
                }
            }
        envelope.icon?.let {
            entries +=
                R_ICON to {
                    packArrayHeader(3)
                    packString(it.name)
                    bytes(unhex(it.foreground.lowercase()))
                    bytes(unhex(it.background.lowercase()))
                }
        }
        envelope.relay?.let {
            entries +=
                R_RELAY to {
                    packArrayHeader(3)
                    packInt(GroupRelay.MODES.indexOf(it.mode))
                    bytes(unhex(it.server))
                    bytes(unhex(it.phone))
                }
        }
        return pack {
            packMapHeader(entries.size)
            entries.forEach { (key, value) ->
                packInt(key)
                value()
            }
        }
    }

    /** Returns (type, data) when [fieldsJson] carries one of our tags. Binary data arrives as hex. */
    fun tag(fieldsJson: String?): Pair<String, String>? {
        if (fieldsJson == null || !fieldsJson.contains("\"${FIELD_CUSTOM_TYPE}\"")) return null
        return try {
            val root = JSONObject(fieldsJson)
            val type = root.optString(FIELD_CUSTOM_TYPE.toString())
            val data = root.optString(FIELD_CUSTOM_DATA.toString())
            if (type == TYPE_GROUP || type == TYPE_GROUP_V1 || type == TYPE_TEAM) type to data else null
        } catch (_: JSONException) {
            null
        }
    }

    /** Parse the hex form of untrusted data. Null means reject. */
    fun parse(hex: String): Envelope? {
        if (hex.length > MAX_DATA_BYTES * 2 || hex.length % 2 != 0) return null
        if (!hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return parse(unhex(hex))
    }

    /** Parse and validate untrusted data. Null means reject. Never throws. */
    fun parse(data: ByteArray): Envelope? {
        if (data.size > MAX_DATA_BYTES) return null
        return runCatching { envelope(data) }.getOrNull()
    }

    private fun envelope(data: ByteArray): Envelope {
        var kind = Kind.MESSAGE
        var groupId: String? = null
        var revision: Int? = null
        var messageId: String? = null
        var target: String? = null
        var emoji: String? = null
        var on = true
        var roster: ByteArray? = null
        var signature: ByteArray? = null
        val keys =
            readMap(data) { key ->
                when (key) {
                    KIND -> {
                        val wire = unpackInt()
                        kind = Kind.entries.first { it.wire == wire && it != Kind.MESSAGE }
                    }
                    GROUP -> groupId = hex(binary(data, ID_BYTES))
                    REVISION -> revision = unpackInt().also { require(it >= 0) }
                    MESSAGE_ID -> messageId = hex(binary(data, ID_BYTES))
                    TARGET -> target = hex(binary(data, TARGET_BYTES))
                    EMOJI -> emoji = text(data).also { require(it.isNotBlank() && it.length <= MAX_EMOJI_LENGTH) }
                    REACTION_OFF -> {
                        require(unpackBoolean())
                        on = false
                    }
                    ROSTER_BYTES -> roster = binary(data, null)
                    SIGNATURE -> signature = binary(data, SIGNATURE_BYTES)
                    else -> throw IllegalArgumentException("Unknown key")
                }
            }
        if (kind == Kind.ROSTER) {
            require(keys == setOf(KIND, ROSTER_BYTES, SIGNATURE))
            return roster(Signed(checkNotNull(roster), checkNotNull(signature)))
        }
        require(roster == null && signature == null)
        when (kind) {
            Kind.MESSAGE -> require(messageId != null)
            Kind.REACTION -> require(target != null && emoji != null)
            else -> Unit
        }
        return Envelope(
            kind = kind,
            groupId = checkNotNull(groupId),
            messageId = messageId,
            revision = checkNotNull(revision),
            target = target,
            emoji = emoji,
            reactionOn = on,
        )
    }

    /** Read a signed roster's contents. Throws on anything out of bounds; the signature is not checked here. */
    private fun roster(signed: Signed): Envelope {
        val data = signed.bytes
        var groupId: String? = null
        var revision: Int? = null
        var name: String? = null
        var members: List<Member>? = null
        var icon: Icon? = null
        var relay: Relay? = null
        readMap(data) { key ->
            when (key) {
                R_GROUP -> groupId = hex(binary(data, ID_BYTES))
                R_REVISION -> revision = unpackInt().also { require(it >= 0) }
                R_NAME -> name = cleanName(text(data))
                R_MEMBERS -> members = members(data)
                R_ICON -> icon = icon(data)
                R_RELAY -> relay = relay(data)
                else -> throw IllegalArgumentException("Unknown key")
            }
        }
        val listed = checkNotNull(members)
        require(listed.isNotEmpty() && listed.first().publicKey.isNotEmpty()) { "No admin key" }
        return Envelope(
            kind = Kind.ROSTER,
            groupId = checkNotNull(groupId),
            name = checkNotNull(name).ifEmpty { null },
            revision = checkNotNull(revision),
            members = listed,
            icon = icon,
            relay = relay,
            signed = signed,
        )
    }

    private fun MessageUnpacker.members(data: ByteArray): List<Member> {
        val count = unpackArrayHeader()
        require(count in 1..MAX_MEMBERS)
        val members =
            List(count) {
                require(unpackArrayHeader() == 2)
                val id = binary(data, null)
                val name = cleanName(text(data))
                when (id.size) {
                    PUBLIC_KEY_BYTES -> Member(address(id), name, hex(id))
                    ID_BYTES -> Member(hex(id), name, "")
                    else -> throw IllegalArgumentException("Neither a key nor an address")
                }
            }
        require(members.distinctBy { it.hash }.size == members.size) { "Listed twice" }
        return members
    }

    private fun MessageUnpacker.icon(data: ByteArray): Icon {
        require(unpackArrayHeader() == 3)
        val name = text(data)
        require(ICON_NAME.matches(name))
        return Icon(name, hex(binary(data, COLOUR_BYTES)).uppercase(), hex(binary(data, COLOUR_BYTES)).uppercase())
    }

    private fun MessageUnpacker.relay(data: ByteArray): Relay {
        require(unpackArrayHeader() == 3)
        val mode = GroupRelay.MODES.toList()[unpackInt()]
        require(mode != GroupRelay.NONE)
        fun node(): String = binary(data, null).also { require(it.isEmpty() || it.size == ID_BYTES) }.let { hex(it) }
        return Relay(mode, node(), node())
    }

    /** A whole map with small integer keys, each once, and nothing after it. Returns the keys. */
    private fun readMap(data: ByteArray, value: MessageUnpacker.(Int) -> Unit): Set<Int> =
        MessagePack.newDefaultUnpacker(data).use { unpacker ->
            val count = unpacker.unpackMapHeader()
            require(count <= SIGNATURE + 1)
            val keys = mutableSetOf<Int>()
            repeat(count) {
                require(unpacker.nextFormat.valueType == ValueType.INTEGER)
                val key = unpacker.unpackInt()
                require(keys.add(key)) { "Key repeated" }
                unpacker.value(key)
            }
            require(!unpacker.hasNext()) { "Data after the end" }
            keys
        }

    /** The declared length is checked against the input before anything is allocated. */
    private fun MessageUnpacker.binary(data: ByteArray, size: Int?): ByteArray {
        val length = unpackBinaryHeader()
        require(length <= data.size && (size == null || length == size))
        return readPayload(length)
    }

    private fun MessageUnpacker.text(data: ByteArray): String {
        val length = unpackRawStringHeader()
        require(length <= data.size && length <= MAX_NAME_BYTES)
        return String(readPayload(length), Charsets.UTF_8)
    }

    private fun pack(build: MessagePacker.() -> Unit): ByteArray =
        MessagePack.newDefaultBufferPacker().use { packer ->
            packer.build()
            packer.toByteArray()
        }

    private fun MessagePacker.bytes(value: ByteArray) {
        packBinaryHeader(value.size)
        writePayload(value)
    }

    /** The lxmf.delivery address belonging to a public key. */
    fun address(publicKey: ByteArray): String {
        require(publicKey.size == PUBLIC_KEY_BYTES)
        val nameHash = sha256("lxmf.delivery".toByteArray(Charsets.UTF_8)).copyOf(NAME_HASH_BYTES)
        val identityHash = sha256(publicKey).copyOf(ID_BYTES)
        return hex(sha256(nameHash + identityHash).copyOf(ID_BYTES))
    }

    /** Strip control and direction-override characters from a peer supplied name. */
    fun cleanName(raw: String): String =
        raw.filterNot { it.isISOControl() || it.code in 0x202A..0x202E || it.code in 0x2066..0x2069 }
            .trim()
            .take(MAX_NAME_LENGTH)

    fun isHex(value: String, length: Int): Boolean = value.length == length && value.all { it in '0'..'9' || it in 'a'..'f' }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun unhex(value: String): ByteArray {
        require(value.length % 2 == 0)
        return ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun sha256(input: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(input)

    /**
     * The database id of a group message. Every member derives the same value,
     * and the sender is part of it so one member cannot overwrite another's.
     */
    fun rowId(groupId: String, senderHash: String, messageId: String): String =
        hex(sha256("$groupId|$senderHash|$messageId".toByteArray(Charsets.UTF_8)))

    /** An unsent copy queued before 0.5.0, turned into today's form. Old rosters are not carried over. */
    fun fromLegacy(json: String): Envelope? =
        runCatching {
            val old = JSONObject(json)
            val kind = Kind.entries.first { it.label == old.getString("k") && it != Kind.ROSTER }
            val groupId = old.getString("g").also { require(isHex(it, HASH_LENGTH)) }
            Envelope(
                kind = kind,
                groupId = groupId,
                messageId = old.optString("m").takeIf { isHex(it, HASH_LENGTH) },
                revision = old.optInt("r", 0),
                target = old.optString("t").takeIf { isHex(it, HASH_LENGTH * 2) },
                emoji = old.optString("e").takeIf { it.isNotBlank() },
                reactionOn = old.optBoolean("on", true),
            )
        }.getOrNull()
}
