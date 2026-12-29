package network.columba.app.groups

import network.columba.app.data.groups.GroupEntity
import network.columba.app.data.groups.GroupRelay
import network.columba.app.data.groups.GroupRules
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.TeamConfig
import network.columba.app.profile.blockedForMember
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GroupProtocolTest {
    private val admin = "a".repeat(32)
    private val me = "b".repeat(32)
    private val other = "c".repeat(32)
    private val stranger = "d".repeat(32)
    private val groupId = "1".repeat(32)

    private fun roster(revision: Int, vararg members: String) =
        GroupWire.Envelope(
            kind = GroupWire.Kind.ROSTER,
            groupId = groupId,
            name = "Family",
            revision = revision,
            members = members.map { GroupWire.Member(it, "n", "") },
        )

    private fun message() = GroupWire.Envelope(GroupWire.Kind.MESSAGE, groupId, messageId = "2".repeat(32))

    private fun known(state: String = GroupRules.STATE_ACTIVE) =
        GroupRules.Known(state, admin, 1, setOf(admin, me, other))

    @Test
    fun envelopeRoundTrips() {
        val sent = roster(3, admin, me)
        assertEquals(sent, GroupWire.parse(sent.encode()))
    }

    @Test
    fun groupIconTravelsWithTheRosterAndJunkIsDropped() {
        val sent = roster(3, admin, me).copy(icon = GroupWire.Icon("star", "FFFFFF", "1E88E5"))
        assertEquals(sent, GroupWire.parse(sent.encode()))
        val junk = sent.copy(icon = GroupWire.Icon("../x", "red", "1E88E5"))
        assertNull(checkNotNull(GroupWire.parse(junk.encode())).icon)
    }

    @Test
    fun relayChoiceTravelsWithTheRosterAndJunkIsDropped() {
        val relay = GroupWire.Relay(GroupRelay.HYBRID, "a".repeat(32), "b".repeat(32))
        val sent = roster(3, admin, me).copy(relay = relay)
        assertEquals(sent, GroupWire.parse(sent.encode()))
        val junk = sent.copy(relay = relay.copy(server = "not an address"))
        assertNull(checkNotNull(GroupWire.parse(junk.encode())).relay)
    }

    @Test
    fun eachPhoneUsesTheRightRelay() {
        fun group(mode: String) =
            GroupEntity(groupId, "me", "Family", admin, 1, GroupRules.STATE_ACTIVE, relayMode = mode, relayServer = "s", relayPhone = "p")
        assertNull(GroupRelay.wanted(group(GroupRelay.NONE), isAdmin = false, serverReachable = true))
        assertEquals("s", GroupRelay.wanted(group(GroupRelay.SERVER), isAdmin = false, serverReachable = false))
        assertEquals("p", GroupRelay.wanted(group(GroupRelay.PHONE), isAdmin = false, serverReachable = true))
        assertNull(GroupRelay.wanted(group(GroupRelay.PHONE), isAdmin = true, serverReachable = true))
        assertEquals("s", GroupRelay.wanted(group(GroupRelay.HYBRID), isAdmin = false, serverReachable = true))
        assertEquals("p", GroupRelay.wanted(group(GroupRelay.HYBRID), isAdmin = false, serverReachable = false))
        assertEquals("s", GroupRelay.wanted(group(GroupRelay.HYBRID), isAdmin = true, serverReachable = false))
    }

    @Test
    fun badEnvelopesAreRejected() {
        assertNull(GroupWire.parse("not json"))
        assertNull(GroupWire.parse("""{"k":"msg","g":"short","m":"${"2".repeat(32)}"}"""))
        assertNull(GroupWire.parse("""{"k":"msg","g":"$groupId"}"""))
        assertNull(GroupWire.parse("""{"k":"delete","g":"$groupId"}"""))
    }

    @Test
    fun namesLoseControlAndDirectionCharacters() {
        assertEquals("Mum", GroupWire.cleanName("‮Mum\n"))
    }

    @Test
    fun tagIsOnlyFoundOnOurTypes() {
        val ours = JSONObject().put("251", GroupWire.TYPE_GROUP).put("252", "{}").toString()
        val theirs = JSONObject().put("251", "something else").toString()
        assertEquals(GroupWire.TYPE_GROUP, GroupWire.tag(ours)?.first)
        assertNull(GroupWire.tag(theirs))
        assertNull(GroupWire.tag("""{"6":"00"}"""))
    }

    @Test
    fun onlyContactsCanInvite() {
        val invite = roster(1, admin, me)
        assertEquals(GroupRules.Decision.Invite, GroupRules.decide(invite, admin, me, null, true))
        assertTrue(GroupRules.decide(invite, admin, me, null, false) is GroupRules.Decision.Ignore)
    }

    @Test
    fun onlyTheAdminCanChangeAGroup() {
        val change = roster(2, admin, me, other, stranger)
        assertEquals(GroupRules.Decision.Update, GroupRules.decide(change, admin, me, known(), true))
        assertTrue(GroupRules.decide(change, other, me, known(), true) is GroupRules.Decision.Ignore)
    }

    @Test
    fun oldRosterCannotBeReplayed() {
        val old = roster(1, admin, me)
        assertTrue(GroupRules.decide(old, admin, me, known(), true) is GroupRules.Decision.Ignore)
    }

    @Test
    fun leavingMeIsRemoval() {
        val without = roster(2, admin, other)
        assertEquals(GroupRules.Decision.Removed, GroupRules.decide(without, admin, me, known(), true))
    }

    @Test
    fun messagesNeedMembershipAndAcceptance() {
        assertEquals(GroupRules.Decision.Deliver, GroupRules.decide(message(), other, me, known(), false))
        assertTrue(GroupRules.decide(message(), stranger, me, known(), true) is GroupRules.Decision.Ignore)
        val invited = known(GroupRules.STATE_INVITED)
        assertTrue(GroupRules.decide(message(), other, me, invited, true) is GroupRules.Decision.Ignore)
    }

    @Test
    fun rowIdDependsOnSender() {
        val id = "2".repeat(32)
        assertFalse(GroupWire.rowId(groupId, admin, id) == GroupWire.rowId(groupId, other, id))
    }

    @Test
    fun overallStatusNeedsEveryone() {
        assertEquals("delivered", GroupRules.overallStatus(listOf("delivered", "delivered")))
        assertEquals("pending", GroupRules.overallStatus(listOf("delivered", "pending")))
        assertEquals("failed", GroupRules.overallStatus(listOf("delivered", "failed")))
        assertEquals("propagated", GroupRules.overallStatus(listOf("delivered", "propagated")))
    }

    @Test
    fun teamConfigRoundTripsAndRefusesOutOfRange() {
        val good =
            TeamConfig(
                sequence = 5,
                relay = admin,
                server = TeamConfig.Server("192.168.1.2", 4242),
                radio = TeamConfig.Radio(925_875_000, 250_000, 9, 5, 17),
                locationSharing = true,
            )
        assertEquals(good, TeamConfig.parse(good.encode()))
        assertNull(TeamConfig.parse(good.copy(radio = good.radio?.copy(txPower = 30)).encode()))
        assertNull(TeamConfig.parse(good.copy(server = TeamConfig.Server("a b\n[x]", 1)).encode()))
        assertNull(TeamConfig.parse(good.copy(delivery = "paper").encode()))
    }

    @Test
    fun membersCannotOpenNetworkOrIdentityScreens() {
        assertTrue(blockedForMember("interface_management"))
        assertTrue(blockedForMember("rnode_wizard?interfaceId={interfaceId}"))
        assertTrue(blockedForMember("identity_manager?base32Key={base32Key}"))
        assertFalse(blockedForMember("theme_management"))
        assertFalse(blockedForMember("chats"))
        assertFalse(blockedForMember("messaging/{destinationHash}/{peerName}"))
    }
}
