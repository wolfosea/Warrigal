package network.columba.app.groups

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.groups.GroupRules
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import network.columba.app.data.groups.ProfileEntity
import network.columba.app.data.groups.TeamConfig
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.storage.AttachmentStorageManager
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.domain.util.HexCodec
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.host.groups.GroupInbound
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The receiving side against real (in memory) databases, as it runs on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GroupInboundTest {
    private val vectors = JSONObject(File("../docs/test-vectors/group_v2.json").readText())
    private val me = address("me")
    private val admin = address("admin")
    private val kid = address("kid")
    private val stranger = address("stranger")
    private val identity = "e".repeat(32)
    private val groupId = vectors.getString("group_id")
    private val messageId = vectors.getString("message_id")

    private fun address(who: String) = vectors.getJSONObject("people").getJSONObject(who).getString("address")

    private lateinit var database: ColumbaDatabase
    private lateinit var groups: GroupsDatabase
    private lateinit var inbound: GroupInbound

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, ColumbaDatabase::class.java).allowMainThreadQueries().build()
        groups = Room.inMemoryDatabaseBuilder(context, GroupsDatabase::class.java).allowMainThreadQueries().build()
        val conversations =
            ConversationRepository(
                database.conversationDao(),
                database.messageDao(),
                database.peerIdentityDao(),
                database.localIdentityDao(),
                AttachmentStorageManager(context),
                database.draftDao(),
                database.threadDao(),
                database,
            )
        inbound = GroupInbound(database, groups, conversations)
        runBlocking {
            database.localIdentityDao().insert(
                LocalIdentityEntity(
                    identityHash = identity,
                    displayName = "Me",
                    destinationHash = me,
                    filePath = "unused",
                    createdTimestamp = 1,
                    lastUsedTimestamp = 1,
                    isActive = true,
                ),
            )
            database.contactDao().insertContact(
                ContactEntity(
                    destinationHash = admin,
                    identityHash = identity,
                    publicKey = null,
                    addedTimestamp = 1,
                    addedVia = "MANUAL",
                ),
            )
        }
    }

    @After
    fun tearDown() {
        database.close()
        groups.close()
    }

    private fun received(
        from: String,
        fields: Map<Int, String>,
        content: String = "hi",
        status: SignatureStatus = SignatureStatus.VERIFIED,
    ): ReceivedMessage {
        val json = JSONObject()
        fields.forEach { (key, value) -> json.put(key.toString(), value) }
        return ReceivedMessage(
            messageHash = "f".repeat(64),
            content = content,
            sourceHash = HexCodec.decodeStrict(from),
            destinationHash = HexCodec.decodeStrict(me),
            timestamp = 100,
            fieldsJson = json.toString(),
            signatureStatus = status,
        )
    }

    private fun wire(from: String, data: String, content: String = "hi") =
        received(
            from,
            mapOf(GroupWire.FIELD_CUSTOM_TYPE to GroupWire.TYPE_GROUP, GroupWire.FIELD_CUSTOM_DATA to data),
            content,
        )

    private fun group(from: String, envelope: GroupWire.Envelope, content: String = "hi") =
        wire(from, GroupWire.hex(envelope.encode()), content)

    private fun case(name: String): JSONObject {
        val cases = vectors.getJSONArray("cases")
        return (0 until cases.length()).map { cases.getJSONObject(it) }.first { it.getString("name") == name }
    }

    private fun invite(from: String = admin) = wire(from, case("first invitation from the admin").getString("data"))

    private fun chat(from: String = admin) =
        group(from, GroupWire.Envelope(GroupWire.Kind.MESSAGE, groupId, messageId = messageId, revision = 2), "dinner")

    /** A group held at revision 2 and accepted, as the vectors expect. */
    private suspend fun joinHeld() {
        inbound.handle(wire(admin, vectors.getJSONObject("held").getString("data")))
        val saved = checkNotNull(groups.dao().group(groupId, identity))
        groups.dao().putGroup(saved.copy(state = GroupRules.STATE_ACTIVE))
    }

    private suspend fun join() {
        inbound.handle(invite())
        val saved = checkNotNull(groups.dao().group(groupId, identity))
        groups.dao().putGroup(saved.copy(state = GroupRules.STATE_ACTIVE))
    }

    @Test
    fun ordinaryMessagesAreLeftAlone() =
        runBlocking {
            assertEquals(GroupInbound.Result.NotTagged, inbound.handle(received(admin, emptyMap())))
        }

    @Test
    fun inviteFromContactWaitsForAcceptance() =
        runBlocking {
            assertTrue(inbound.handle(invite()) is GroupInbound.Result.Stored)
            assertEquals(GroupRules.STATE_INVITED, groups.dao().group(groupId, identity)?.state)
        }

    @Test
    fun inviteFromStrangerIsDropped() =
        runBlocking {
            assertEquals(GroupInbound.Result.Consumed, inbound.handle(invite(stranger)))
            assertNull(groups.dao().group(groupId, identity))
        }

    @Test
    fun inviteCannotTakeOverSomeonesChat() =
        runBlocking {
            database.contactDao().insertContact(
                ContactEntity(
                    destinationHash = groupId,
                    identityHash = identity,
                    publicKey = null,
                    addedTimestamp = 1,
                    addedVia = "MANUAL",
                ),
            )
            assertEquals(GroupInbound.Result.Consumed, inbound.handle(invite()))
            assertNull(groups.dao().group(groupId, identity))
        }

    @Test
    fun unverifiedSignatureIsDropped() =
        runBlocking {
            val forged = invite().copy(signatureStatus = SignatureStatus.INVALID)
            inbound.handle(forged)
            assertNull(groups.dao().group(groupId, identity))
        }

    @Test
    fun memberMessageIsStoredOnceInTheGroupChat() =
        runBlocking {
            join()
            assertTrue(inbound.handle(chat()) is GroupInbound.Result.Stored)
            assertEquals(GroupInbound.Result.Consumed, inbound.handle(chat()))
            val rowId = GroupWire.rowId(groupId, admin, messageId)
            val row = checkNotNull(database.messageDao().getMessageById(rowId, identity))
            assertEquals(groupId, row.conversationHash)
            assertEquals(admin, JSONObject(row.fieldsJson.orEmpty()).getString(GroupInbound.SENDER_KEY))
        }

    @Test
    fun strangerCannotPostToTheGroup() =
        runBlocking {
            join()
            assertEquals(GroupInbound.Result.Consumed, inbound.handle(chat(stranger)))
        }

    @Test
    fun reactionIsRecordedAgainstTheMessage() =
        runBlocking {
            join()
            inbound.handle(chat())
            val rowId = GroupWire.rowId(groupId, admin, messageId)
            inbound.handle(
                group(admin, GroupWire.Envelope(GroupWire.Kind.REACTION, groupId, target = rowId, emoji = "👍")),
            )
            val row = checkNotNull(database.messageDao().getMessageById(rowId, identity))
            assertEquals(admin, JSONObject(row.reactionsJson.orEmpty()).getJSONArray("👍").getString(0))
        }

    @Test
    fun sharedVectorsAreHandledAsDescribed() =
        runBlocking {
            val cases = vectors.getJSONArray("cases")
            for (index in 0 until cases.length()) {
                val vector = cases.getJSONObject(index)
                val name = vector.getString("name")
                reset()
                if (vector.getString("state") == "joined") joinHeld()
                val before = groups.dao().group(groupId, identity)
                val result = inbound.handle(wire(vector.getString("sender"), vector.getString("data")))
                val after = groups.dao().group(groupId, identity)
                when (vector.getString("expect")) {
                    "invited" -> assertEquals(name, GroupRules.STATE_INVITED, after?.state)
                    "updated" -> assertEquals(name, 3, after?.revision)
                    "removed" -> assertEquals(name, GroupRules.STATE_REMOVED, after?.state)
                    "message" -> assertTrue(name, result is GroupInbound.Result.Stored)
                    else -> {
                        assertEquals(name, GroupInbound.Result.Consumed, result)
                        assertEquals(name, before, after)
                    }
                }
                assertEquals(name, admin, after?.adminHash ?: admin)
            }
        }

    @Test
    fun theSignedRosterIsKeptExactlyAsItArrived() =
        runBlocking {
            joinHeld()
            val roster = checkNotNull(groups.dao().roster(groupId, identity))
            val again = GroupWire.parse(vectors.getJSONObject("held").getString("data"))
            assertEquals(GroupWire.Signed(roster.bytes, roster.signature), again?.signed)
        }

    @Test
    fun someoneBehindIsQueuedForTheRosterOnce() =
        runBlocking {
            joinHeld()
            val behind = group(kid, GroupWire.Envelope(GroupWire.Kind.MESSAGE, groupId, messageId = messageId, revision = 1))
            inbound.handle(behind)
            val queued = checkNotNull(groups.dao().catchup(groupId, identity, kid))
            assertEquals(2, queued.revision)
            // I am not the admin, so I wait before sending.
            assertTrue(queued.dueAt > System.currentTimeMillis() + 60_000)
            inbound.handle(behind)
            assertEquals(queued, groups.dao().catchup(groupId, identity, kid))
            // Sent once: not again for hours.
            groups.dao().putCatchup(queued.copy(sentAt = System.currentTimeMillis()))
            inbound.handle(behind)
            assertTrue(checkNotNull(groups.dao().catchup(groupId, identity, kid)).sentAt > 0)
        }

    @Test
    fun aQueuedRosterIsDroppedWhenTheyCatchUp() =
        runBlocking {
            joinHeld()
            inbound.handle(group(kid, GroupWire.Envelope(GroupWire.Kind.MESSAGE, groupId, messageId = messageId, revision = 1)))
            inbound.handle(group(kid, GroupWire.Envelope(GroupWire.Kind.JOIN, groupId, revision = 2)))
            assertNull(groups.dao().catchup(groupId, identity, kid))
        }

    @Test
    fun theOldFormatGetsANeedsUpdatingNotice() =
        runBlocking {
            joinHeld()
            val old =
                received(
                    kid,
                    mapOf(
                        GroupWire.FIELD_CUSTOM_TYPE to GroupWire.TYPE_GROUP_V1,
                        GroupWire.FIELD_CUSTOM_DATA to """{"k":"msg","g":"$groupId","r":2,"m":"$messageId"}""",
                    ),
                )
            val result = inbound.handle(old)
            assertTrue(result is GroupInbound.Result.Stored && result.preview.contains("needs updating"))
            assertEquals(GroupInbound.Result.Consumed, inbound.handle(old))
        }

    @Test
    fun teamSettingsOnlyFromMyAdmin() =
        runBlocking {
            groups.dao().putProfile(ProfileEntity(mode = "member", adminHash = admin))

            fun config(from: String) =
                received(
                    from,
                    mapOf(
                        GroupWire.FIELD_CUSTOM_TYPE to GroupWire.TYPE_TEAM,
                        GroupWire.FIELD_CUSTOM_DATA to TeamConfig(sequence = 7, blockUnknown = true).encode(),
                    ),
                )
            inbound.handle(config(stranger))
            inbound.handle(config(admin).copy(signatureStatus = SignatureStatus.UNVERIFIED))
            assertEquals(0, pendingSettings())
            inbound.handle(config(admin))
            assertEquals(1, pendingSettings())
        }

    private fun reset() {
        tearDown()
        setUp()
    }

    private suspend fun pendingSettings(): Int {
        val cursor = groups.query("SELECT COUNT(*) FROM team_inbox", null)
        return cursor.use {
            it.moveToFirst()
            it.getInt(0)
        }
    }
}
