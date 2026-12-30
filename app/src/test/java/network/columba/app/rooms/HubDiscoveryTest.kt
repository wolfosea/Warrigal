package network.columba.app.rooms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubDiscoveryTest {
    private fun announce(proto: String, name: Any) = Cbor.encode(mapOf("proto" to proto, "v" to 1, "hub" to name))

    @Test
    fun readsTheNameFromAHubAnnouncement() {
        assertEquals("Sydney hub", HubDiscovery.name(announce("rrc", "Sydney hub")))
        assertEquals("", HubDiscovery.name(announce("rrc", 7)))
    }

    @Test
    fun otherAnnouncementsAreIgnored() {
        assertNull(HubDiscovery.name(announce("other", "x")))
        assertNull(HubDiscovery.name(byteArrayOf()))
        assertNull(HubDiscovery.name("plain text".toByteArray()))
    }

    @Test
    fun longNamesAreCut() {
        assertTrue(checkNotNull(HubDiscovery.name(announce("rrc", "a".repeat(200)))).length <= 64)
    }

    @Test
    fun theNewestEntryForAnAddressWinsAndTheListIsLimited() {
        val merged =
            HubDiscovery.merge(
                listOf(HeardHub("a", "Old", 1), HeardHub("b", "B", 5)),
                listOf(HeardHub("a", "New", 9)),
            )
        assertEquals(listOf("New", "B"), merged.map { it.name })
        val many = (0 until 150).map { HeardHub("$it", "$it", it.toLong()) }
        assertEquals(HubDiscovery.MAX_HUBS, HubDiscovery.merge(emptyList(), many).size)
    }

    @Test
    fun searchLooksAtNameAndAddress() {
        assertTrue(HubDiscovery.matches("", "Family", "c07410a0"))
        assertTrue(HubDiscovery.matches(" fam ", "Family", "c07410a0"))
        assertTrue(HubDiscovery.matches("C074", "Family", "c07410a0"))
        assertFalse(HubDiscovery.matches("club", "Family", "c07410a0"))
    }
}
