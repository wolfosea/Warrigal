package network.columba.app.data.groups

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Wire format for Columba Teams. A group message is an ordinary end to end
 * encrypted LXMF message sent separately to every member, with a small tag in
 * the LXMF custom fields. No server and no change to LXMF is needed.
 */
object GroupWire {
    const val FIELD_CUSTOM_TYPE = 0xFB
    const val FIELD_CUSTOM_DATA = 0xFC
    const val TYPE_GROUP = "columba.group/1"
    const val TYPE_TEAM = "columba.team/1"

    const val MAX_MEMBERS = 50
    const val AIRTIME_WARNING_MEMBERS = 10
    const val MAX_NAME_LENGTH = 40
    private const val MAX_EMOJI_LENGTH = 16
    private const val HASH_LENGTH = 32
    private const val PUBLIC_KEY_LENGTH = 128
    private const val MAX_DATA_LENGTH = 32_000

    private val ICON_NAME = Regex("[a-z0-9-]{1,64}")
    private val COLOUR = Regex("[0-9A-Fa-f]{6}")

    enum class Kind(val wire: String) {
        ROSTER("roster"),
        JOIN("join"),
        LEAVE("leave"),
        MESSAGE("msg"),
        REACTION("react"),
    }

    data class Member(val hash: String, val name: String, val publicKey: String)

    /** A group's picture: an icon name and two RGB hex colours. */
    data class Icon(val name: String, val foreground: String, val background: String)

    /** The group's relay: a [GroupRelay] mode and the node hashes it needs. */
    data class Relay(val mode: String, val server: String = "", val phone: String = "")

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
    ) {
        fun encode(): String {
            val json = JSONObject().put("k", kind.wire).put("g", groupId).put("r", revision)
            messageId?.let { json.put("m", it) }
            name?.let { json.put("n", it) }
            target?.let { json.put("t", it) }
            emoji?.let { json.put("e", it).put("on", reactionOn) }
            icon?.let { json.put("ic", JSONArray().put(it.name).put(it.foreground).put(it.background)) }
            relay?.let { json.put("rl", JSONArray().put(it.mode).put(it.server).put(it.phone)) }
            if (members.isNotEmpty()) {
                val array = JSONArray()
                members.forEach { array.put(JSONArray().put(it.hash).put(it.name).put(it.publicKey)) }
                json.put("mem", array)
            }
            return json.toString()
        }

        fun toFields(): Map<Int, Any> = mapOf(FIELD_CUSTOM_TYPE to TYPE_GROUP, FIELD_CUSTOM_DATA to encode())
    }

    /** Returns (type, data) when [fieldsJson] carries one of our tags. */
    fun tag(fieldsJson: String?): Pair<String, String>? {
        if (fieldsJson == null || !fieldsJson.contains("\"${FIELD_CUSTOM_TYPE}\"")) return null
        return try {
            val root = JSONObject(fieldsJson)
            val type = root.optString(FIELD_CUSTOM_TYPE.toString())
            val data = root.optString(FIELD_CUSTOM_DATA.toString())
            if (type == TYPE_GROUP || type == TYPE_TEAM) type to data else null
        } catch (_: JSONException) {
            null
        }
    }

    /** Parse and validate untrusted envelope data. Null means reject. */
    fun parse(data: String): Envelope? {
        if (data.length > MAX_DATA_LENGTH) return null
        return try {
            val json = JSONObject(data)
            val kind = Kind.entries.firstOrNull { it.wire == json.optString("k") } ?: return null
            val groupId = json.optString("g").takeIf { isHex(it, HASH_LENGTH) } ?: return null
            val members = parseMembers(json.optJSONArray("mem")) ?: return null
            val messageId = json.optString("m").takeIf { isHex(it, HASH_LENGTH) }
            val target = json.optString("t").takeIf { isHex(it, HASH_LENGTH * 2) }
            val emoji = json.optString("e").takeIf { it.isNotBlank() && it.length <= MAX_EMOJI_LENGTH }
            val valid =
                when (kind) {
                    Kind.MESSAGE -> messageId != null
                    Kind.REACTION -> target != null && emoji != null
                    Kind.ROSTER -> members.isNotEmpty()
                    Kind.JOIN, Kind.LEAVE -> true
                }
            if (!valid) return null
            Envelope(
                kind = kind,
                groupId = groupId,
                messageId = messageId,
                name = cleanName(json.optString("n")).ifEmpty { null },
                revision = json.optInt("r", 0),
                members = members,
                target = target,
                emoji = emoji,
                reactionOn = json.optBoolean("on", true),
                icon = parseIcon(json.optJSONArray("ic")),
                relay = parseRelay(json.optJSONArray("rl")),
            )
        } catch (_: JSONException) {
            null
        }
    }

    /** A picture that does not look like one is dropped, not the whole message. */
    private fun parseIcon(array: JSONArray?): Icon? {
        if (array == null) return null
        val icon = Icon(array.optString(0), array.optString(1), array.optString(2))
        val valid =
            ICON_NAME.matches(icon.name) && COLOUR.matches(icon.foreground) && COLOUR.matches(icon.background)
        return icon.takeIf { valid }
    }

    private fun parseRelay(array: JSONArray?): Relay? {
        if (array == null) return null
        val relay = Relay(array.optString(0), array.optString(1), array.optString(2))
        val hashes = listOf(relay.server, relay.phone).all { it.isEmpty() || isHex(it, HASH_LENGTH) }
        return relay.takeIf { relay.mode in GroupRelay.MODES && relay.mode != GroupRelay.NONE && hashes }
    }

    private fun parseMembers(array: JSONArray?): List<Member>? {
        if (array == null) return emptyList()
        if (array.length() > MAX_MEMBERS) return null
        val members = ArrayList<Member>(array.length())
        for (index in 0 until array.length()) {
            val entry = array.optJSONArray(index) ?: return null
            val hash = entry.optString(0)
            val key = entry.optString(2)
            if (!isHex(hash, HASH_LENGTH) || (key.isNotEmpty() && !isHex(key, PUBLIC_KEY_LENGTH))) return null
            members.add(Member(hash, cleanName(entry.optString(1)), key))
        }
        return members.distinctBy { it.hash }
    }

    /** Strip control and direction-override characters from a peer supplied name. */
    fun cleanName(raw: String): String =
        raw.filterNot { it.isISOControl() || it.code in 0x202A..0x202E || it.code in 0x2066..0x2069 }
            .trim()
            .take(MAX_NAME_LENGTH)

    fun isHex(value: String, length: Int): Boolean = value.length == length && value.all { it in '0'..'9' || it in 'a'..'f' }

    /**
     * The database id of a group message. Every member derives the same value,
     * and the sender is part of it so one member cannot overwrite another's.
     */
    fun rowId(groupId: String, senderHash: String, messageId: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest("$groupId|$senderHash|$messageId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
