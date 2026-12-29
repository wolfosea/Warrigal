package network.columba.app.groups

import network.columba.app.data.groups.TeamControl
import network.columba.app.data.groups.TeamControl.Iface
import network.columba.app.data.groups.TeamControl.Op
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TeamControlTest {
    private val server =
        Iface(1, "TCPClient", "Home server", true, """{"target_host":"10.0.0.2","target_port":4242,"passphrase":"secret"}""")
    private val radio =
        Iface(
            2,
            "RNode",
            "Radio",
            true,
            """{"connection_mode":"ble","target_device_name":"RNode 1A2B","target_device_address":"AA:BB",""" +
                """"frequency":915000000,"bandwidth":125000}""",
        )
    private val current = listOf(server, radio)

    private fun refused(vararg ops: Op) {
        assertThrows(IllegalArgumentException::class.java) { TeamControl.plan(current, ops.toList()) }
    }

    @Test
    fun `adding fills in defaults and checks what is needed`() {
        val add = Op.Add("TCPClient", "Backup", true, mapOf("target_host" to "example.org"))
        val added = TeamControl.plan(current, listOf(add)).added.single()
        val json = JSONObject(added.json)
        assertEquals(4242L, json.getLong("target_port"))
        assertEquals("full", json.getString("mode"))
        refused(Op.Add("TCPClient", "Backup", true, emptyMap()))
        refused(Op.Add("RNode", "Second radio", true, mapOf("frequency" to "915000000")))
        refused(Op.Add("Serial", "Cable", true, emptyMap()))
    }

    @Test
    fun `editing keeps what was not sent, including the passphrase`() {
        val changed = TeamControl.plan(current, listOf(Op.Edit(1, null, null, mapOf("target_port" to "5000")))).changed.single()
        val json = JSONObject(changed.json)
        assertEquals(5000L, json.getLong("target_port"))
        assertEquals("secret", json.getString("passphrase"))
        assertEquals("Home server", changed.name)
        val cleared = TeamControl.plan(current, listOf(Op.Edit(1, null, null, mapOf("passphrase" to "")))).changed.single()
        assertFalse(JSONObject(cleared.json).has("passphrase"))
    }

    @Test
    fun `a new radio forgets the old Bluetooth address`() {
        val op = Op.Edit(2, null, null, mapOf("target_device_name" to "RNode 9F9F"))
        assertFalse(JSONObject(TeamControl.plan(current, listOf(op)).changed.single().json).has("target_device_address"))
    }

    @Test
    fun `values outside the limits and unknown fields are refused`() {
        refused(Op.Edit(1, null, null, mapOf("target_port" to "70000")))
        refused(Op.Edit(1, null, null, mapOf("target_host" to "bad host")))
        refused(Op.Edit(2, null, null, mapOf("tx_power" to "30")))
        refused(Op.Edit(2, null, null, mapOf("usb_device_id" to "4")))
        refused(Op.Edit(9, null, false, emptyMap()))
        refused(Op.Edit(1, "Radio", null, emptyMap()))
        assertNotNull(TeamControl.settingsProblem(mapOf("identity" to "x")))
        assertNotNull(TeamControl.settingsProblem(mapOf("announce_hours" to "48")))
        assertNull(TeamControl.settingsProblem(mapOf("announce_hours" to "4", "relay" to "")))
    }

    @Test
    fun `a member can never be left with nothing switched on`() {
        refused(Op.Edit(1, null, false, emptyMap()), Op.Remove(2))
        refused(Op.Remove(1), Op.Remove(2))
        val plan = TeamControl.plan(current, listOf(Op.Remove(1)))
        assertEquals(listOf(server), plan.removed)
    }

    @Test
    fun `changes survive the trip and reports hide passphrases`() {
        val control =
            TeamControl.Control(
                7,
                listOf(Op.Remove(2), Op.Edit(1, "Base", true, mapOf("mode" to "gateway")), Op.Add("UDP", "U", false, emptyMap())),
                mapOf("delivery" to "propagated"),
            )
        assertEquals(control, TeamControl.parseControl(TeamControl.encode(control)))

        val report = TeamControl.Report(7, 100, current.map(TeamControl::describe), mapOf("announce_hours" to "3"), "no")
        val body = TeamControl.encode(report)
        assertFalse(body.contains("secret\""))
        assertFalse(body.contains("AA:BB"))
        assertTrue(TeamControl.parseReport(body)!!.interfaces.first().secretsSet.contains("passphrase"))
        assertEquals(report, TeamControl.parseReport(body))
        assertNull(TeamControl.parseReport("not json"))
        assertNull(TeamControl.parseControl("""{"seq":1,"ifs":[{"op":"wipe"}],"set":{}}"""))
    }
}
