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

/** The receiving side against real (in memory) databases, as it runs on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GroupInboundTest {
    private val me = "b".repeat(32)
    private val admin = "a".repeat(32)
    private val stranger = "d".repeat(32)
    private val identity = "e".repeat(32)
    private val groupId = "1".repeat(32)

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

    private fun group(from: String, envelope: GroupWire.Envelope, content: String = "hi") =
        received(
            from,
            mapOf(GroupWire.FIELD_CUSTOM_TYPE to GroupWire.TYPE_GROUP, GroupWire.FIELD_CUSTOM_DATA to envelope.encode()),
            content,
        )

    private fun invite(from: String = admin) =
        group(
            from,
            GroupWire.Envelope(
                GroupWire.Kind.ROSTER,
                groupId,
                name = "Family",
                revision = 1,
                members = listOf(GroupWire.Member(from, "Dad", ""), GroupWire.Member(me, "Me", "")),
            ),
        )

    private fun chat(from: String = admin) =
        group(from, GroupWire.Envelope(GroupWire.Kind.MESSAGE, groupId, messageId = "2".repeat(32)), "dinner")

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
            val takeover =
                group(
                    admin,
                    GroupWire.Envelope(
                        GroupWire.Kind.ROSTER,
                        admin,
                        name = "Family",
                        revision = 1,
                        members = listOf(GroupWire.Member(admin, "Dad", ""), GroupWire.Member(me, "Me", "")),
                    ),
                )
            assertEquals(GroupInbound.Result.Consumed, inbound.handle(takeover))
            assertNull(groups.dao().group(admin, identity))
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
            val rowId = GroupWire.rowId(groupId, admin, "2".repeat(32))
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
            val rowId = GroupWire.rowId(groupId, admin, "2".repeat(32))
            inbound.handle(
                group(admin, GroupWire.Envelope(GroupWire.Kind.REACTION, groupId, target = rowId, emoji = "👍")),
            )
            val row = checkNotNull(database.messageDao().getMessageById(rowId, identity))
            assertEquals(admin, JSONObject(row.reactionsJson.orEmpty()).getJSONArray("👍").getString(0))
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

    private suspend fun pendingSettings(): Int {
        val cursor = groups.query("SELECT COUNT(*) FROM team_inbox", null)
        return cursor.use {
            it.moveToFirst()
            it.getInt(0)
        }
    }
}
