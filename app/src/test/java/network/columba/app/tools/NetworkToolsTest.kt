package network.columba.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkToolsTest {
    private fun node(
        address: String,
        kind: NodeKind,
        hops: Int,
        via: String,
        name: String? = null,
        owner: String? = null,
    ) = MeshNode(address, kind, name, owner, hops, via, 0L)

    private val all =
        listOf(
            node("aa", NodeKind.RADIO, 1, "RNodeInterface[Radio]", owner = "one"),
            node("bb", NodeKind.PAGE, 1, "RNodeInterface[Radio]", name = "Hill repeater", owner = "one"),
            node("cc", NodeKind.PERSON, 4, "TCPInterface[Hub/host:4242]", name = "Sam", owner = "two"),
        )

    @Test
    fun `the list is narrowed by node type, link type and search`() {
        assertEquals(listOf("aa", "bb", "cc"), NodeFilter().apply(all).map { it.address })
        assertEquals(listOf("aa"), NodeFilter(kind = NodeKind.RADIO).apply(all).map { it.address })
        assertEquals(listOf("cc"), NodeFilter(linkType = LinkType.TCP).apply(all).map { it.address })
        assertEquals(listOf("aa", "bb"), NodeFilter(neighboursOnly = true).apply(all).map { it.address })
        assertEquals(listOf("cc"), NodeFilter(search = "sa").apply(all).map { it.address })
    }

    @Test
    fun `a repeater's probe address takes the name its page address announced`() {
        assertEquals("Hill repeater", named(all, emptyMap()).first().name)
    }

    @Test
    fun `nodes are read from the service`() {
        val parsed =
            MeshNode.parseList("""{"nodes":[{"dest":"ab","kind":"radio","name":null,"owner":null,"hops":2,"interface":"BLEInterface[x]","seen":5}]}""")
        assertEquals(NodeKind.RADIO, parsed.single().kind)
        assertEquals(LinkType.BLUETOOTH, parsed.single().linkType)
        assertNull(parsed.single().name)
        assertEquals(5_000L, parsed.single().heardAt)
    }

    @Test
    fun `a result is set out as rows`() {
        val result = LinkTest.parse("""{"done":true,"hops":3,"rtt":2.5,"lookup":0.4,"rssi":-97,"snr":6.5,"bitrate":1200}""")
        assertEquals(listOf("RSSI" to "-97 dBm", "SNR" to "6.5 dB"), result.signalRows())
        assertEquals(listOf("There and back" to "2.5 s", "Finding the route" to "400 ms"), result.timeRows())
        assertEquals(listOf("Hops" to "3", "Interface speed" to "1.2 kbps"), result.routeRows())
    }

    @Test
    fun `signal that was not measured says so`() {
        assertEquals("not reported", LinkTest.parse("""{"done":true,"rtt":0.4}""").signalRows().first().second)
    }

    @Test
    fun `history survives being written and read, and old tests are dropped`() {
        val sample = Sample("ab", 10L, rssi = -90, snr = 4.5, roundTripSeconds = 1.2, hops = 1)
        assertEquals(sample, Sample.parse(sample.toLine()))
        assertNull(Sample.parse("not a sample"))
        val now = HistoryRange.MONTH.millis + 100
        assertEquals(listOf(now), Sample.prune(listOf(sample, sample.copy(at = now)), now).map { it.at })
    }

    @Test
    fun `saved nodes are listed newest first with their name`() {
        val samples = listOf(Sample("ab", 1L, name = "Hill"), Sample("cd", 2L), Sample("ab", 3L))
        assertEquals(listOf(NodeLog("ab", "Hill", 2, 3L), NodeLog("cd", null, 1, 2L)), NodeLog.of(samples))
    }

    @Test
    fun `pinging every minute always ends within the hour`() {
        val fast = Watch.starting("ab", null, null, PingEvery.ONE, PingFor.UNTIL_STOPPED, 0L)
        assertEquals(3_600_000L, fast.endsAt)
        assertNull(Watch.starting("ab", null, null, PingEvery.FIFTEEN, PingFor.UNTIL_STOPPED, 0L).endsAt)
    }

    @Test
    fun `graph points are placed along the chosen range`() {
        val now = HistoryRange.SIX_HOURS.millis
        val samples = listOf(Sample("ab", 0L, rssi = -100), Sample("ab", now / 2, rssi = -80), Sample("ab", now))
        val points = chartPoints(samples, HistoryRange.SIX_HOURS, now) { it.rssi?.toDouble() }
        assertEquals(listOf(ChartPoint(0f, -100f), ChartPoint(0.5f, -80f)), points)
    }

    @Test
    fun `interface names are cut down to what the user called them`() {
        assertEquals("My hub", shortInterfaceName("TCPInterface[My hub/example.net:4242]"))
        assertEquals("plain", shortInterfaceName("plain"))
    }

    @Test
    fun `page limits are kept in range and blank means none`() {
        assertEquals(Long.MAX_VALUE, pageLimitsOf("", "").maxBytesOrNone)
        assertEquals(60, pageLimitsOf("", "").timeoutSeconds)
        assertEquals(10, pageLimitsOf("1", "2000").timeoutSeconds)
        assertEquals(2_000L, pageLimitsOf("600", "2000").maxBytesOrNone)
    }
}
