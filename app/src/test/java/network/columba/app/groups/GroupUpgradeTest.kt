package network.columba.app.groups

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import network.columba.app.data.groups.GroupMemberDeliveryEntity
import network.columba.app.data.groups.GroupWire
import network.columba.app.data.groups.GroupsDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Groups saved by 0.4.0 must still be there after the upgrade, and the sizes we quote must hold. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class GroupUpgradeTest {
    /** The tables as version 3 of the database had them. */
    private val versionThree =
        listOf(
            "CREATE TABLE chat_groups (groupId TEXT NOT NULL, identityHash TEXT NOT NULL, name TEXT NOT NULL, " +
                "adminHash TEXT NOT NULL, revision INTEGER NOT NULL, state TEXT NOT NULL, " +
                "needsBroadcast INTEGER NOT NULL, relayMode TEXT NOT NULL DEFAULT '', " +
                "relayServer TEXT NOT NULL DEFAULT '', relayPhone TEXT NOT NULL DEFAULT '', " +
                "useRelay INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(groupId, identityHash))",
            "CREATE TABLE group_members (groupId TEXT NOT NULL, identityHash TEXT NOT NULL, memberHash TEXT NOT NULL, " +
                "name TEXT NOT NULL, publicKey TEXT NOT NULL, joined INTEGER NOT NULL, " +
                "PRIMARY KEY(groupId, identityHash, memberHash))",
            "CREATE TABLE group_deliveries (messageId TEXT NOT NULL, identityHash TEXT NOT NULL, " +
                "memberHash TEXT NOT NULL, lxmfHash TEXT NOT NULL, status TEXT NOT NULL, attempts INTEGER NOT NULL, " +
                "lastAttempt INTEGER NOT NULL, PRIMARY KEY(messageId, identityHash, memberHash))",
            "CREATE TABLE group_outbox (messageId TEXT NOT NULL, identityHash TEXT NOT NULL, groupId TEXT NOT NULL, " +
                "envelope TEXT NOT NULL, content TEXT NOT NULL, attachmentPath TEXT, attachmentKind TEXT, " +
                "attachmentMeta TEXT, createdAt INTEGER NOT NULL, PRIMARY KEY(messageId, identityHash))",
            "CREATE TABLE profile (id INTEGER NOT NULL, mode TEXT NOT NULL, adminHash TEXT, " +
                "lastSequence INTEGER NOT NULL, exitPinHash TEXT, PRIMARY KEY(id))",
            "CREATE TABLE team_members (memberHash TEXT NOT NULL, name TEXT NOT NULL, publicKey TEXT NOT NULL, " +
                "confirmed INTEGER NOT NULL, appliedSequence INTEGER NOT NULL, updatedAt INTEGER NOT NULL, " +
                "state TEXT NOT NULL DEFAULT '', PRIMARY KEY(memberHash))",
            "CREATE TABLE team_inbox (sequence INTEGER NOT NULL, body TEXT NOT NULL, PRIMARY KEY(sequence))",
            "INSERT INTO chat_groups VALUES ('g1','me','Family','admin',4,'ACTIVE',0,'','','',0)",
            "INSERT INTO chat_groups VALUES ('g2','me','Old','admin',1,'LEFT',0,'','','',0)",
            "INSERT INTO group_members VALUES ('g1','me','admin','Dad','',1)",
        )

    @Test
    fun groupsSurviveAndAreMarkedForASignedRoster() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val path = context.getDatabasePath("upgrade.db").also { it.parentFile?.mkdirs() }
            SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
                versionThree.forEach { old.execSQL(it) }
                old.version = 3
            }
            val upgraded =
                Room.databaseBuilder(context, GroupsDatabase::class.java, "upgrade.db")
                    .addMigrations(*GroupsDatabase.MIGRATIONS)
                    .allowMainThreadQueries()
                    .build()
            val group = checkNotNull(upgraded.dao().group("g1", "me"))
            assertEquals("Family" to 4, group.name to group.revision)
            assertTrue(group.needsBroadcast)
            assertEquals(false, upgraded.dao().group("g2", "me")?.needsBroadcast)
            assertEquals("Dad", upgraded.dao().members("g1", "me").single().name)
            assertNull(upgraded.dao().roster("g1", "me"))
            upgraded.dao().putMemberDelivery(GroupMemberDeliveryEntity("g1", "me", "mum", 5))
            assertEquals(5L, upgraded.dao().observeMemberDeliveries("g1", "me").first().single().deliveredAt)
            upgraded.close()
        }

    @Test
    fun theSizesQuotedInTheDocumentsHold() {
        val vectors = JSONObject(File("../docs/test-vectors/group_v2.json").readText())
        val sizes = vectors.getJSONObject("sizes")
        val roster = checkNotNull(GroupWire.parse(vectors.getString("ten_person_roster")))
        assertEquals(10, roster.members.size)
        assertEquals(sizes.getInt("roster10_after"), roster.encode().size)
        val message =
            GroupWire.Envelope(
                GroupWire.Kind.MESSAGE,
                vectors.getString("group_id"),
                messageId = vectors.getString("message_id"),
                revision = 2,
            )
        assertEquals(sizes.getInt("message_after"), message.encode().size)
    }
}
