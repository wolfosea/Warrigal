package network.columba.app.tools

import network.columba.app.data.repository.Announce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkToolsTest {
    private fun heard(name: String, hops: Int, at: Long, on: String) =
        Announce(
            destinationHash = name.padEnd(32, '0'),
            peerName = name,
            publicKey = ByteArray(0),
            appData = null,
            hops = hops,
            lastSeenTimestamp = at,
            nodeType = "PEER",
            receivingInterface = on,
        )

    private val all = listOf(heard("near", 1, 1, "radio"), heard("far", 4, 2, "internet"), heard("newer", 1, 3, "internet"))

    @Test
    fun `neighbours are one hop away, newest first`() {
        assertEquals(listOf("newer", "near"), neighbours(all, NeighbourFilter()).shown.map { it.peerName })
    }

    @Test
    fun `the list can be searched and narrowed to one interface`() {
        val everyone = NeighbourFilter(neighboursOnly = false)
        assertEquals(listOf("far"), neighbours(all, everyone.copy(search = "FA")).shown.map { it.peerName })
        assertEquals(listOf("near"), neighbours(all, everyone.copy(heardOn = "radio")).shown.map { it.peerName })
        assertEquals(listOf("internet", "radio"), neighbours(all, everyone).heardOn)
    }

    @Test
    fun `a result without signal figures says so`() {
        val lines = LinkTest.parse("""{"done":true,"hops":2,"interface":"TCP","rtt":0.42,"rssi":null,"snr":null}""").lines()
        assertEquals(listOf("Path: 2 hops", "Sent over: TCP", "Round trip: 420 ms", "Signal: not reported (only radio links report it)"), lines)
    }

    @Test
    fun `signal over more than one hop is not passed off as the far end`() {
        val lines = LinkTest.parse("""{"done":true,"hops":3,"rtt":2.5,"rssi":-97,"snr":6.5}""").lines()
        assertTrue(lines.contains("Signal: RSSI -97 dBm, SNR 6.5 dB"))
        assertTrue(lines.any { it.endsWith("not the far end.") })
        assertTrue(lines.contains("Round trip: 2.5 s"))
    }

    @Test
    fun `a failure shows the reason`() {
        assertEquals(listOf("No path found"), LinkTest.parse("""{"done":true,"stage":"Looking for a path","problem":"No path found"}""").lines())
    }

    @Test
    fun `interface names are cut down to what the user called them`() {
        assertEquals("My hub", shortInterfaceName("TCPInterface[My hub/example.net:4242]"))
        assertEquals("Auto Discovery", shortInterfaceName("AutoInterface[Auto Discovery]"))
        assertEquals("plain", shortInterfaceName("plain"))
    }
}
