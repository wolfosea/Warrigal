package network.columba.app.rooms

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RrcSessionTest {
    private val me = ByteArray(16) { 1 }
    private val other = ByteArray(16) { 2 }
    private val hub = ByteArray(16) { 3 }
    private var clock = 1_000L
    private val session = RrcSession(me, "Con") { clock }

    private fun from(
        type: Int,
        room: String? = null,
        body: Any? = null,
        source: ByteArray = hub,
        nick: String? = null,
        id: ByteArray = RrcWire.newId(),
    ) = session.receive(RrcWire.encode(type, source, room, body, nick, id))

    private fun joinFamily() {
        session.join("#Family", "secret")
        from(RrcWire.T_JOINED, "family")
    }

    private val room get() = session.rooms.single()

    @Test
    fun `envelope survives encoding and decoding`() {
        val id = RrcWire.newId()
        val decoded = RrcWire.decode(RrcWire.encode(RrcWire.T_MSG, me, "family", "héllo", "Con", id))!!
        assertEquals(RrcWire.T_MSG, decoded.type)
        assertArrayEquals(id, decoded.id)
        assertArrayEquals(me, decoded.source)
        assertEquals("family", decoded.room)
        assertEquals("héllo", decoded.body)
        assertEquals("Con", decoded.nick)
    }

    @Test
    fun `cbor matches the standard encoding`() {
        // {0: 1, 1: "a", 2: [true, null, -5], 3: h'0102', 4: 1000}
        val expected = "a500010161610283f5f62403420102041903e8"
        val value = linkedMapOf(0 to 1, 1 to "a", 2 to listOf(true, null, -5), 3 to byteArrayOf(1, 2), 4 to 1000)
        assertEquals(expected, RrcSession.hex(Cbor.encode(value)))
        val back = Cbor.decode(Cbor.encode(value)) as Map<*, *>
        assertEquals(1000L, back[4L])
        assertEquals(listOf(true, null, -5L), back[2L])
    }

    @Test
    fun `rubbish from a hub is ignored`() {
        assertNull(RrcWire.decode(byteArrayOf()))
        assertNull(RrcWire.decode(byteArrayOf(0x5B, 0x7F, -1, -1, -1, -1, -1, -1, -1)))
        assertNull(RrcWire.decode(ByteArray(2000) { 0x81.toByte() }))
        assertTrue(session.receive("not cbor".toByteArray()).isEmpty())
    }

    @Test
    fun `welcome names the hub and sets the message limit`() {
        from(RrcWire.T_WELCOME, body = mapOf(0 to "Home", 3 to mapOf(2 to 10)))
        assertTrue(session.welcomed)
        assertEquals("Home", session.hubName)
        joinFamily()
        val failure = runCatching { session.say("family", "far too long for this hub") }
        assertTrue(failure.isFailure)
    }

    @Test
    fun `join sends the password and appears once the hub agrees`() {
        val sent = RrcWire.decode(session.join("#Family", "secret"))!!
        assertEquals("family", sent.room)
        assertEquals("secret", sent.body)
        assertTrue(session.rooms.isEmpty())
        from(RrcWire.T_JOINED, "family")
        assertTrue(room.joined)
    }

    @Test
    fun `a wrong password is explained`() {
        session.join("family", "nope")
        from(RrcWire.T_ERROR, "family", "bad key (+k)")
        assertEquals("family: Wrong or missing room password", session.error)
        assertTrue(session.rooms.isEmpty())
    }

    @Test
    fun `my message is shown at once and ticked when the hub sends it back`() {
        joinFamily()
        val sent = RrcWire.decode(session.say("family", " hi "))!!
        assertEquals("hi", sent.body)
        assertEquals(false, room.lines.last().delivered)
        from(RrcWire.T_MSG, "family", "hi", source = me, nick = "Con", id = sent.id)
        assertTrue(room.lines.last().delivered)
        assertEquals(1, room.lines.count { !it.system })
    }

    @Test
    fun `other people's messages count as unread until the room is opened`() {
        joinFamily()
        from(RrcWire.T_MSG, "family", "dinner", source = other, nick = "Sam")
        assertEquals("Sam", room.lines.last().name)
        assertEquals(1, room.unread)
        session.openRoom = "family"
        assertEquals(0, room.unread)
    }

    @Test
    fun `direction tricks are stripped from names and text`() {
        joinFamily()
        from(RrcWire.T_MSG, "family", "a\u202Eb\u0007c", source = other, nick = "S\u202Eam")
        assertEquals("abc", room.lines.last().text)
        assertEquals("Sam", room.lines.last().name)
    }

    @Test
    fun `ping is answered with the same body`() {
        val reply = RrcWire.decode(from(RrcWire.T_PING, body = 12.5).single())!!
        assertEquals(RrcWire.T_PONG, reply.type)
        assertEquals(12.5, reply.body)
    }

    @Test
    fun `room list in one notice`() {
        session.listRequest()
        from(RrcWire.T_NOTICE, body = "Registered public rooms:\n  lobby - General - chat\n  linux - (none)")
        assertEquals(listOf(ListedRoom("lobby", "General - chat"), ListedRoom("linux", null)), session.listedRooms)
    }

    @Test
    fun `room list as one notice per room`() {
        from(RrcWire.T_NOTICE, body = "Registered public rooms:")
        from(RrcWire.T_NOTICE, body = "  lobby")
        from(RrcWire.T_NOTICE, body = "  linux - Penguins")
        from(RrcWire.T_NOTICE, body = "Welcome all")
        assertEquals(listOf("lobby", "linux"), session.listedRooms.map { it.name })
        assertEquals(listOf("Welcome all"), session.hubNotices)
    }

    @Test
    fun `leaving removes the room and rejoining after a reconnect keeps history`() {
        joinFamily()
        session.say("family", "before the drop")
        val next = RrcSession(me, "Con") { clock }
        next.restore(session.rooms, "family")
        assertEquals("family", next.openRoom)
        assertEquals(false, next.rooms.single().joined)
        next.receive(RrcWire.encode(RrcWire.T_JOINED, hub, "family"))
        assertTrue(next.rooms.single().joined)
        assertTrue(next.rooms.single().lines.any { it.text == "before the drop" })
        next.leave("family")
        assertTrue(next.rooms.isEmpty())
    }

    @Test
    fun `hub addresses are read as typed or pasted`() {
        assertEquals("c07410a0".repeat(4), RoomsStore.address(" <" + "C07410A0".repeat(4) + "> "))
        assertNull(RoomsStore.address("c07410a0"))
        assertNull(RoomsStore.address("z".repeat(32)))
    }
}
