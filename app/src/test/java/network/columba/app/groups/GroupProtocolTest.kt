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

    /** A roster as it would be parsed: signatures are checked by GroupInbound, not here. */
    private fun signedRoster(envelope: GroupWire.Envelope): GroupWire.Envelope =
        envelope.copy(signed = GroupWire.Signed(GroupWire.rosterBytes(envelope), ByteArray(GroupWire.SIGNATURE_BYTES)))

    private fun keyed(seed: Int, name: String): GroupWire.Member {
        val key = ByteArray(GroupWire.PUBLIC_KEY_BYTES) { (seed + it).toByte() }
        return GroupWire.Member(GroupWire.address(key), name, GroupWire.hex(key))
    }

    private fun sent(revision: Int = 3) =
        signedRoster(roster(revision).copy(members = listOf(keyed(1, "Dad"), GroupWire.Member(me, "Me", ""))))

    @Test
    fun envelopeRoundTrips() {
        val roster = sent()
        assertEquals(roster, GroupWire.parse(roster.encode()))
        listOf(
            message().copy(revision = 4),
            GroupWire.Envelope(GroupWire.Kind.JOIN, groupId, revision = 1),
            GroupWire.Envelope(GroupWire.Kind.LEAVE, groupId),
            GroupWire.Envelope(GroupWire.Kind.REACTION, groupId, target = "3".repeat(64), emoji = "👍", reactionOn = false),
        ).forEach { assertEquals(it, GroupWire.parse(it.encode())) }
    }

    @Test
    fun groupIconAndRelayTravelWithTheRoster() {
        val roster =
            signedRoster(
                sent().copy(
                    icon = GroupWire.Icon("star", "FFFFFF", "1E88E5"),
                    relay = GroupWire.Relay(GroupRelay.HYBRID, "a".repeat(32), "b".repeat(32)),
                ),
            )
        assertEquals(roster, GroupWire.parse(roster.encode()))
    }

    @Test
    fun aMemberWithAKeyIsSentWithoutTheAddress() {
        val roster = sent()
        val bytes = GroupWire.hex(checkNotNull(roster.signed).bytes)
        assertFalse(bytes.contains(roster.members.first().hash))
        assertTrue(bytes.contains(roster.members.first().publicKey))
        assertEquals(roster.members, checkNotNull(GroupWire.parse(roster.encode())).members)
    }

    @Test
    fun unsentCopiesFromTheOldFormatAreConverted() {
        val old = """{"k":"msg","g":"$groupId","r":2,"m":"${"2".repeat(32)}"}"""
        assertEquals(message().copy(revision = 2), GroupWire.fromLegacy(old))
        assertNull(GroupWire.fromLegacy("""{"k":"roster","g":"$groupId","r":2}"""))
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
        assertNull(GroupWire.parse("not hex"))
        assertNull(GroupWire.parse("""{"k":"msg"}"""))
        assertNull(GroupWire.parse(ByteArray(GroupWire.MAX_DATA_BYTES + 1)))
        assertNull(GroupWire.parse(ByteArray(0)))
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
    fun onlyTheAdminsRosterChangesAGroup() {
        val change = roster(2, admin, me, other, stranger)
        assertEquals(GroupRules.Decision.Update, GroupRules.decide(change, admin, me, known(), true))
        // Passed on by a member it still counts; from anyone else, or signed by anyone else, it does not.
        assertEquals(GroupRules.Decision.Update, GroupRules.decide(change, other, me, known(), false))
        assertTrue(GroupRules.decide(change, stranger, me, known(), true) is GroupRules.Decision.Ignore)
        val takeover = roster(2, other, me, admin)
        assertTrue(GroupRules.decide(takeover, other, me, known(), true) is GroupRules.Decision.Ignore)
    }

    @Test
    fun comingBackAfterLeavingNeedsTheAdminThemselves() {
        val again = roster(2, admin, me, other)
        val left = known(GroupRules.STATE_LEFT)
        assertEquals(GroupRules.Decision.Invite, GroupRules.decide(again, admin, me, left, true))
        assertTrue(GroupRules.decide(again, other, me, left, true) is GroupRules.Decision.Ignore)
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
        // Members connect their own radio; the team's settings are then put on it.
        assertFalse(blockedForMember("rnode_wizard?interfaceId={interfaceId}"))
        assertTrue(blockedForMember("tcp_client_wizard"))
        assertTrue(blockedForMember("identity_manager?base32Key={base32Key}"))
        assertFalse(blockedForMember("theme_management"))
        assertFalse(blockedForMember("chats"))
        assertFalse(blockedForMember("messaging/{destinationHash}/{peerName}"))
    }
}
