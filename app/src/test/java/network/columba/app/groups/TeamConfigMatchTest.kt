package network.columba.app.groups

import network.columba.app.data.groups.TeamConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TeamConfigMatchTest {
    private val radio = TeamConfig.Radio(915_000_000, 125_000, 8, 5, 17, "camp", "secret phrase")
    private val server = TeamConfig.Server("example.org", 4242, "camp", "secret phrase")

    @Test
    fun theAdminsSettingsArriveWhole() {
        val sent = TeamConfig(sequence = 5, radio = radio, server = server, keepPin = true)
        assertEquals(sent, TeamConfig.parse(sent.encode()))
    }

    @Test
    fun settingsWithoutAPassphraseStillRead() {
        val sent = TeamConfig(sequence = 5, radio = radio.copy(networkName = null, passphrase = null))
        assertEquals(sent, TeamConfig.parse(sent.encode()))
    }

    @Test
    fun anOverlongPassphraseIsRefused() {
        assertNull(TeamConfig.parse(TeamConfig(sequence = 5, radio = radio.copy(passphrase = "x".repeat(200))).encode()))
    }
}
