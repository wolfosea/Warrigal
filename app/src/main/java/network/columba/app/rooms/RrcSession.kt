// SPDX-License-Identifier: MPL-2.0
// Protocol handling ported from Eridanus (torlando-tech), MPL-2.0.
package network.columba.app.rooms

import network.columba.app.domain.util.HexCodec

/** One line in a room: a message, or something the hub said about the room. */
data class RoomLine(
    val id: String,
    val name: String,
    val text: String,
    val time: Long,
    val mine: Boolean = false,
    /** For my own messages: the hub has sent it back, so the room has it. */
    val delivered: Boolean = false,
    val system: Boolean = false,
)

data class Room(
    val name: String,
    val joined: Boolean = false,
    val topic: String? = null,
    val lines: List<RoomLine> = emptyList(),
    val unread: Int = 0,
)

data class ListedRoom(val name: String, val topic: String?)

/**
 * What one connection to a hub knows. Every call returns the packets to send,
 * so this has no network or Android code in it and can be tested on its own.
 * Text from the hub is treated as untrusted: it is cleaned and bounded.
 */
class RrcSession(
    private val self: ByteArray,
    var nick: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    var welcomed = false
        private set
    var hubName: String? = null
        private set
    var error: String? = null
    var openRoom: String? = null
        set(value) {
            field = value
            if (value != null) edit(value) { it.copy(unread = 0) }
        }

    private val roomsByName = LinkedHashMap<String, Room>()
    private val listed = LinkedHashMap<String, ListedRoom>()
    private val notices = ArrayDeque<String>()
    private var listUntil = 0L
    private var maxBodyBytes = MAX_BODY_BYTES

    val rooms: List<Room> get() = roomsByName.values.toList()
    val listedRooms: List<ListedRoom> get() = listed.values.toList()
    val hubNotices: List<String> get() = notices.toList()

    /** Keep what was on screen across a reconnect. The hub does not send old messages again. */
    fun restore(rooms: List<Room>, open: String?) {
        rooms.forEach { roomsByName[it.name] = it.copy(joined = false) }
        openRoom = open?.takeIf { it in roomsByName }
    }

    fun hello(): ByteArray =
        RrcWire.encode(
            RrcWire.T_HELLO,
            self,
            body = mapOf(0 to "Columba Teams", 1 to "1", 2 to mapOf(0 to true, 1 to true)),
            nick = nick,
        )

    fun join(room: String, key: String?): ByteArray {
        val name = roomName(room)
        require(name.isNotEmpty()) { "Enter a room name" }
        error = null
        return RrcWire.encode(RrcWire.T_JOIN, self, room = name, body = key?.takeIf { it.isNotEmpty() }, nick = nick)
    }

    fun leave(room: String): ByteArray {
        val name = roomName(room)
        roomsByName.remove(name)
        if (openRoom == name) openRoom = null
        return RrcWire.encode(RrcWire.T_PART, self, room = name)
    }

    fun say(room: String, text: String): ByteArray {
        val name = roomName(room)
        val body = text.trim()
        require(body.isNotEmpty()) { "Enter a message" }
        // A line starting with "/" is a hub command; its answer comes back as a notice.
        require(body.toByteArray().size <= maxBodyBytes) { "Too long: keep it under $maxBodyBytes characters" }
        val id = RrcWire.newId()
        if (!body.startsWith("/")) add(name, RoomLine(hex(id), nick, body, now(), mine = true))
        return RrcWire.encode(RrcWire.T_MSG, self, room = name, body = body, nick = nick, id = id)
    }

    fun listRequest(): ByteArray {
        listed.clear()
        listUntil = 0L
        return RrcWire.encode(RrcWire.T_MSG, self, body = "/list", nick = nick)
    }

    /** Handle one packet from the hub. Returns packets to send back. */
    fun receive(bytes: ByteArray): List<ByteArray> {
        val envelope = RrcWire.decode(bytes) ?: return emptyList()
        val room = envelope.room?.let { roomName(it) }?.takeIf { it.isNotEmpty() }
        when (envelope.type) {
            RrcWire.T_WELCOME -> welcome(envelope.body)
            RrcWire.T_JOINED -> if (room != null) joined(room, envelope)
            RrcWire.T_PARTED -> if (room != null) parted(room, envelope)
            RrcWire.T_MSG, RrcWire.T_ACTION -> if (room != null) message(room, envelope)
            RrcWire.T_NOTICE -> (envelope.body as? String)?.let { notice(room, it) }
            RrcWire.T_ERROR -> failed(room, envelope.body as? String)
            RrcWire.T_PING -> return listOf(RrcWire.encode(RrcWire.T_PONG, self, body = envelope.body))
        }
        return emptyList()
    }

    /** A long notice, such as a big room list, arrives as a transfer instead. */
    fun receiveResource(bytes: ByteArray) = notice(null, String(bytes, Charsets.UTF_8))

    private fun welcome(body: Any?) {
        welcomed = true
        val map = body as? Map<*, *> ?: return
        hubName = (map[0L] as? String)?.let { clean(it, MAX_NAME) }
        val limit = (map[3L] as? Map<*, *>)?.get(2L) as? Long
        if (limit != null) maxBodyBytes = limit.coerceIn(1L, MAX_BODY_BYTES.toLong()).toInt()
    }

    private fun joined(room: String, envelope: RrcWire.Envelope) {
        val current = roomsByName[room]
        if (current?.joined != true) {
            if (roomsByName.size >= MAX_ROOMS && current == null) return
            roomsByName[room] = (current ?: Room(room)).copy(joined = true)
            system(room, "You joined")
            return
        }
        val someone = (envelope.body as? List<*>)?.firstOrNull() as? ByteArray
        if (someone != null && !someone.contentEquals(self)) system(room, "${who(envelope.nick, someone)} joined")
    }

    private fun parted(room: String, envelope: RrcWire.Envelope) {
        val body = envelope.body
        val someone = body as? ByteArray ?: (body as? List<*>)?.firstOrNull() as? ByteArray
        if (someone == null || someone.contentEquals(self)) {
            roomsByName.remove(room)
            if (openRoom == room) openRoom = null
        } else {
            system(room, "${who(envelope.nick, someone)} left")
        }
    }

    private fun message(room: String, envelope: RrcWire.Envelope) {
        val text = (envelope.body as? String)?.let { clean(it, MAX_TEXT) } ?: return
        if (roomsByName[room]?.joined != true) return
        val id = hex(envelope.id)
        val mine = envelope.source.contentEquals(self)
        if (mine && roomsByName[room]?.lines?.any { it.id == id && it.mine } == true) {
            edit(room) { r -> r.copy(lines = r.lines.map { if (it.id == id) it.copy(delivered = true) else it }) }
            return
        }
        val name = who(envelope.nick, envelope.source)
        val shown = if (envelope.type == RrcWire.T_ACTION) "* $name $text" else text
        add(room, RoomLine(id, name, shown, now(), mine = mine, delivered = mine))
        if (!mine && openRoom != room) edit(room) { it.copy(unread = it.unread + 1) }
    }

    private fun failed(room: String?, text: String?) {
        val message = clean(text ?: "The hub refused that", MAX_TEXT)
        val friendly =
            when {
                message.startsWith("bad key") -> "Wrong or missing room password"
                message.startsWith("invite-only") -> "That room is invite only"
                message.startsWith("banned") -> "You are banned from that room"
                else -> message
            }
        error = if (room != null) "$room: $friendly" else friendly
        if (room != null && roomsByName[room]?.joined == true) system(room, friendly)
    }

    private fun notice(room: String?, raw: String) {
        if (room != null) {
            val text = clean(raw, MAX_TEXT)
            val topic = ROOM_INFO.find(text)?.groupValues?.get(1)
            if (topic != null) {
                edit(room) { it.copy(topic = topic.takeIf { t -> t != "(none)" }) }
            } else if (roomsByName[room]?.joined == true) {
                system(room, text)
            }
            return
        }
        if (roomList(raw)) return
        notices.addLast(clean(raw, MAX_TEXT))
        while (notices.size > MAX_NOTICES) notices.removeFirst()
        openRoom?.let { system(it, clean(raw, MAX_TEXT)) }
    }

    /** The answer to "/list": one notice with a line per room, or one notice per room. */
    private fun roomList(raw: String): Boolean {
        val lines = raw.lines()
        val header = lines.firstOrNull()?.trim()
        if (header == "Registered public rooms:" || header == "Rooms:") {
            listed.clear()
            lines.drop(1).forEach { addListed(it) }
            listUntil = now() + LIST_WINDOW_MS
            return true
        }
        if (header == "No public rooms registered") {
            listed.clear()
            return true
        }
        if (now() <= listUntil && raw.startsWith(" ") && lines.all { it.isBlank() || it.startsWith(" ") }) {
            lines.forEach { addListed(it) }
            listUntil = now() + LIST_WINDOW_MS
            return true
        }
        return false
    }

    private fun addListed(line: String) {
        if (!line.startsWith(" ") || listed.size >= MAX_LISTED) return
        val text = clean(line.trim(), MAX_TEXT)
        if (text.isEmpty() || text.startsWith("-")) return
        val name = roomName(text.substringBefore(" - "))
        val topic = text.substringAfter(" - ", "").trim().takeIf { it.isNotEmpty() && it != "(none)" }
        if (name.isNotEmpty()) listed[name] = ListedRoom(name, topic)
    }

    private fun system(room: String, text: String) = add(room, RoomLine(hex(RrcWire.newId()), "", text, now(), system = true))

    private fun add(room: String, line: RoomLine) = edit(room) { it.copy(lines = (it.lines + line).takeLast(MAX_LINES)) }

    private fun edit(room: String, change: (Room) -> Room) {
        roomsByName[room]?.let { roomsByName[room] = change(it) }
    }

    private fun who(nick: String?, hash: ByteArray): String =
        nick?.let { clean(it, MAX_NAME) }?.takeIf { it.isNotBlank() } ?: hex(hash).take(8)

    companion object {
        const val MAX_BODY_BYTES = 350
        private const val MAX_TEXT = 4000
        private const val MAX_NAME = 32
        private const val MAX_LINES = 500
        private const val MAX_ROOMS = 50
        private const val MAX_LISTED = 500
        private const val MAX_NOTICES = 50
        private const val LIST_WINDOW_MS = 15_000L
        private val ROOM_INFO = Regex("""^room \S+: (?:un)?registered; mode=[^;]*; topic=(.*)$""")

        fun roomName(name: String): String = clean(name, 64).trim().removePrefix("#").lowercase()

        /** Drop control and text-direction characters, and keep it to a sane length. */
        fun clean(text: String, max: Int): String =
            text
                .filter { it == '\n' || !(it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069') }
                .take(max)

        fun hex(bytes: ByteArray): String = HexCodec.encode(bytes)
    }
}
