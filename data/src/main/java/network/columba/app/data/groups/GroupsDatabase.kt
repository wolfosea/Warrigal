package network.columba.app.data.groups

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "chat_groups", primaryKeys = ["groupId", "identityHash"])
data class GroupEntity(
    val groupId: String,
    val identityHash: String,
    val name: String,
    val adminHash: String,
    val revision: Int,
    val state: String,
    /** Set when a member left and the admin still has to send the new list. */
    val needsBroadcast: Boolean = false,
    /** One of [GroupRelay]'s modes, chosen by the admin. Empty for no group relay. */
    val relayMode: String = "",
    val relayServer: String = "",
    /** The node hash of the admin's phone when it hosts the relay. */
    val relayPhone: String = "",
    /** This phone follows the group's relay. Only ever true for one group. */
    val useRelay: Boolean = false,
)

@Entity(tableName = "group_members", primaryKeys = ["groupId", "identityHash", "memberHash"])
data class GroupMemberEntity(
    val groupId: String,
    val identityHash: String,
    val memberHash: String,
    val name: String,
    val publicKey: String,
    val joined: Boolean = false,
)

/** One member's copy of an outgoing group message or reaction. */
@Entity(tableName = "group_deliveries", primaryKeys = ["messageId", "identityHash", "memberHash"])
data class GroupDeliveryEntity(
    val messageId: String,
    val identityHash: String,
    val memberHash: String,
    val lxmfHash: String,
    val status: String,
    val attempts: Int,
    val lastAttempt: Long,
)

/** When a member's phone last confirmed it received something from this one. */
@Entity(tableName = "group_member_delivery", primaryKeys = ["groupId", "identityHash", "memberHash"])
data class GroupMemberDeliveryEntity(
    val groupId: String,
    val identityHash: String,
    val memberHash: String,
    val deliveredAt: Long,
)

/** What is needed to send an outgoing group message again. */
@Entity(tableName = "group_outbox", primaryKeys = ["messageId", "identityHash"])
data class GroupOutboxEntity(
    val messageId: String,
    val identityHash: String,
    val groupId: String,
    val envelope: String,
    val content: String,
    val attachmentPath: String?,
    /** "image", "file" or "audio". */
    val attachmentKind: String?,
    /** Image format, file name or audio mode. */
    val attachmentMeta: String?,
    val createdAt: Long,
)

/** The newest roster the admin signed, kept byte for byte so it can be passed on. */
@Entity(tableName = "group_rosters", primaryKeys = ["groupId", "identityHash"])
class GroupRosterEntity(
    val groupId: String,
    val identityHash: String,
    val revision: Int,
    val bytes: ByteArray,
    val signature: ByteArray,
)

/** A member who is behind on the roster. Kept after sending, to limit how often. */
@Entity(tableName = "group_catchups", primaryKeys = ["groupId", "identityHash", "memberHash"])
data class GroupCatchupEntity(
    val groupId: String,
    val identityHash: String,
    val memberHash: String,
    /** The revision to send. */
    val revision: Int,
    val dueAt: Long,
    /** 0 until sent. */
    val sentAt: Long = 0,
)

/** Single row: how this install is used. */
@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey val id: Int = 0,
    val mode: String,
    val adminHash: String? = null,
    val lastSequence: Long = 0,
    val exitPinHash: String? = null,
)

/** A phone this admin manages, or one asking to be managed. */
@Entity(tableName = "team_members")
data class TeamMemberEntity(
    @PrimaryKey val memberHash: String,
    val name: String,
    val publicKey: String,
    val confirmed: Boolean,
    val appliedSequence: Long = 0,
    val updatedAt: Long,
    /** The last settings report from this member's phone, as received. */
    val state: String = "",
)

/** Settings received from the admin, waiting for the app to apply them. */
@Entity(tableName = "team_inbox")
data class TeamInboxEntity(
    @PrimaryKey val sequence: Long,
    val body: String,
)

@Dao
@Suppress("TooManyFunctions")
interface GroupDao {
    @Query("SELECT * FROM chat_groups WHERE groupId = :groupId AND identityHash = :identityHash")
    suspend fun group(groupId: String, identityHash: String): GroupEntity?

    @Query("SELECT * FROM chat_groups WHERE groupId = :groupId AND identityHash = :identityHash")
    fun observeGroup(groupId: String, identityHash: String): Flow<GroupEntity?>

    @Query("SELECT * FROM chat_groups ORDER BY name")
    fun observeGroups(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM chat_groups WHERE needsBroadcast = 1")
    fun observeNeedingBroadcast(): Flow<List<GroupEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM chat_groups WHERE groupId = :groupId)")
    suspend fun isGroup(groupId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putGroup(group: GroupEntity)

    @Query("SELECT * FROM group_members WHERE groupId = :groupId AND identityHash = :identityHash ORDER BY name")
    suspend fun members(groupId: String, identityHash: String): List<GroupMemberEntity>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId AND identityHash = :identityHash ORDER BY name")
    fun observeMembers(groupId: String, identityHash: String): Flow<List<GroupMemberEntity>>

    @Query("SELECT * FROM group_members")
    suspend fun allMembers(): List<GroupMemberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMember(member: GroupMemberEntity)

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND identityHash = :identityHash AND memberHash = :memberHash")
    suspend fun removeMember(groupId: String, identityHash: String, memberHash: String)

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND identityHash = :identityHash")
    suspend fun clearMembers(groupId: String, identityHash: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDelivery(delivery: GroupDeliveryEntity)

    @Query("SELECT * FROM group_deliveries WHERE lxmfHash = :lxmfHash")
    suspend fun deliveryByHash(lxmfHash: String): GroupDeliveryEntity?

    @Query("SELECT * FROM group_deliveries WHERE messageId = :messageId AND identityHash = :identityHash")
    suspend fun deliveries(messageId: String, identityHash: String): List<GroupDeliveryEntity>

    @Query("SELECT * FROM group_deliveries WHERE identityHash = :identityHash")
    fun observeDeliveries(identityHash: String): Flow<List<GroupDeliveryEntity>>

    @Query("SELECT * FROM group_deliveries WHERE memberHash = :memberHash AND status = 'failed'")
    suspend fun failedFor(memberHash: String): List<GroupDeliveryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMemberDelivery(delivery: GroupMemberDeliveryEntity)

    @Query("SELECT * FROM group_member_delivery WHERE groupId = :groupId AND identityHash = :identityHash")
    fun observeMemberDeliveries(groupId: String, identityHash: String): Flow<List<GroupMemberDeliveryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putOutbox(item: GroupOutboxEntity)

    @Query("SELECT * FROM group_outbox WHERE messageId = :messageId AND identityHash = :identityHash")
    suspend fun outbox(messageId: String, identityHash: String): GroupOutboxEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRoster(roster: GroupRosterEntity)

    @Query("SELECT * FROM group_rosters WHERE groupId = :groupId AND identityHash = :identityHash")
    suspend fun roster(groupId: String, identityHash: String): GroupRosterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCatchup(catchup: GroupCatchupEntity)

    @Query("SELECT * FROM group_catchups WHERE groupId = :groupId AND identityHash = :identityHash AND memberHash = :memberHash")
    suspend fun catchup(groupId: String, identityHash: String, memberHash: String): GroupCatchupEntity?

    @Query("SELECT * FROM group_catchups WHERE sentAt = 0 ORDER BY dueAt")
    fun observePendingCatchups(): Flow<List<GroupCatchupEntity>>

    @Query(
        "DELETE FROM group_catchups WHERE groupId = :groupId AND identityHash = :identityHash " +
            "AND memberHash = :memberHash AND sentAt = 0",
    )
    suspend fun cancelCatchup(groupId: String, identityHash: String, memberHash: String)

    @Query("SELECT * FROM profile WHERE id = 0")
    suspend fun profile(): ProfileEntity?

    @Query("SELECT * FROM profile WHERE id = 0")
    fun observeProfile(): Flow<ProfileEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putProfile(profile: ProfileEntity)

    @Query("SELECT * FROM team_members ORDER BY name")
    fun observeTeam(): Flow<List<TeamMemberEntity>>

    @Query("SELECT * FROM team_members WHERE memberHash = :memberHash")
    suspend fun teamMember(memberHash: String): TeamMemberEntity?

    @Query("SELECT COUNT(*) FROM team_members WHERE confirmed = 0")
    suspend fun pendingTeamRequests(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTeamMember(member: TeamMemberEntity)

    @Query("DELETE FROM team_members WHERE memberHash = :memberHash")
    suspend fun removeTeamMember(memberHash: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putTeamInbox(item: TeamInboxEntity)

    @Query("SELECT * FROM team_inbox ORDER BY sequence")
    fun observeTeamInbox(): Flow<List<TeamInboxEntity>>

    @Query("DELETE FROM team_inbox WHERE sequence <= :sequence")
    suspend fun clearTeamInbox(sequence: Long)
}

/**
 * Kept apart from the main Columba database so the upstream schema and its
 * migrations are untouched. Both app processes open it.
 */
@Database(
    entities = [
        GroupEntity::class,
        GroupMemberEntity::class,
        GroupDeliveryEntity::class,
        GroupOutboxEntity::class,
        ProfileEntity::class,
        TeamMemberEntity::class,
        TeamInboxEntity::class,
        GroupRosterEntity::class,
        GroupCatchupEntity::class,
        GroupMemberDeliveryEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class GroupsDatabase : RoomDatabase() {
    abstract fun dao(): GroupDao

    companion object {
        @Volatile
        private var instance: GroupsDatabase? = null

        private val ADD_RELAY =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    listOf("relayMode", "relayServer", "relayPhone").forEach {
                        db.execSQL("ALTER TABLE chat_groups ADD COLUMN $it TEXT NOT NULL DEFAULT ''")
                    }
                    db.execSQL("ALTER TABLE chat_groups ADD COLUMN useRelay INTEGER NOT NULL DEFAULT 0")
                }
            }

        private val ADD_MEMBER_STATE =
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE team_members ADD COLUMN state TEXT NOT NULL DEFAULT ''")
                }
            }

        /** 0.5.0: signed rosters. Every group is marked so that its admin sends a signed one. */
        internal val ADD_SIGNED_ROSTERS =
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `group_rosters` (`groupId` TEXT NOT NULL, " +
                            "`identityHash` TEXT NOT NULL, `revision` INTEGER NOT NULL, `bytes` BLOB NOT NULL, " +
                            "`signature` BLOB NOT NULL, PRIMARY KEY(`groupId`, `identityHash`))",
                    )
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `group_catchups` (`groupId` TEXT NOT NULL, " +
                            "`identityHash` TEXT NOT NULL, `memberHash` TEXT NOT NULL, `revision` INTEGER NOT NULL, " +
                            "`dueAt` INTEGER NOT NULL, `sentAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`groupId`, `identityHash`, `memberHash`))",
                    )
                    db.execSQL("UPDATE chat_groups SET needsBroadcast = 1 WHERE state = 'ACTIVE'")
                }
            }

        private val ADD_MEMBER_DELIVERY =
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `group_member_delivery` (`groupId` TEXT NOT NULL, " +
                            "`identityHash` TEXT NOT NULL, `memberHash` TEXT NOT NULL, `deliveredAt` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`groupId`, `identityHash`, `memberHash`))",
                    )
                }
            }

        /** Public so the upgrade can be tested against a real version 3 database. */
        val MIGRATIONS = arrayOf(ADD_RELAY, ADD_MEMBER_STATE, ADD_SIGNED_ROSTERS, ADD_MEMBER_DELIVERY)

        fun get(context: Context): GroupsDatabase =
            instance ?: synchronized(this) {
                instance ?: Room
                    .databaseBuilder(context.applicationContext, GroupsDatabase::class.java, "columba_groups.db")
                    .enableMultiInstanceInvalidation()
                    .addMigrations(*MIGRATIONS)
                    .build()
                    .also { instance = it }
            }
    }
}
