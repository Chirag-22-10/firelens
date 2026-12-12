package app.firelens.core.database

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Non-sensitive key/value preferences. Credentials never go here (see SecureStore). */
@Entity(tableName = "kv")
data class KvEntity(@PrimaryKey val key: String, val value: String)

/** Cached API payloads (JSON), isolated by account and project. */
@Entity(tableName = "cache", primaryKeys = ["accountId", "projectId", "kind", "cacheKey"])
data class CacheEntity(
    val accountId: String,
    val projectId: String,
    val kind: String,
    val cacheKey: String,
    val json: String,
    val fetchedAt: Long,
)

/** A local copy of a Remote Config template taken before publish or rollback. */
@Entity(tableName = "rc_backup", indices = [Index("accountId", "projectId")])
data class RcBackupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: String,
    val projectId: String,
    val versionNumber: String?,
    val etag: String?,
    val templateJson: String,
    val reason: String,
    val createdAt: Long,
)

@Entity(tableName = "alerts", indices = [Index(value = ["accountId", "dedupKey"], unique = true)])
data class AlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: String,
    val projectId: String,
    val dedupKey: String,
    val type: String,
    val severity: String,
    val title: String,
    val message: String,
    val createdAt: Long,
    val read: Boolean = false,
)

@Dao
interface KvDao {
    @Query("SELECT value FROM kv WHERE `key` = :key")
    suspend fun get(key: String): String?

    @Query("SELECT value FROM kv WHERE `key` = :key")
    fun observe(key: String): Flow<String?>

    @Upsert
    suspend fun put(entity: KvEntity)

    @Query("DELETE FROM kv WHERE `key` = :key")
    suspend fun remove(key: String)

    @Query("DELETE FROM kv WHERE `key` LIKE :prefix || '%'")
    suspend fun removePrefix(prefix: String)
}

@Dao
interface CacheDao {
    @Query("SELECT * FROM cache WHERE accountId = :accountId AND projectId = :projectId AND kind = :kind AND cacheKey = :key")
    suspend fun get(accountId: String, projectId: String, kind: String, key: String): CacheEntity?

    @Upsert
    suspend fun put(entity: CacheEntity)

    @Query("DELETE FROM cache WHERE accountId = :accountId")
    suspend fun clearAccount(accountId: String)

    @Query("DELETE FROM cache")
    suspend fun clearAll()
}

@Dao
interface RcBackupDao {
    @Insert
    suspend fun insert(entity: RcBackupEntity): Long

    @Query("SELECT * FROM rc_backup WHERE accountId = :accountId AND projectId = :projectId ORDER BY createdAt DESC")
    fun observe(accountId: String, projectId: String): Flow<List<RcBackupEntity>>

    @Query("SELECT * FROM rc_backup WHERE id = :id")
    suspend fun get(id: Long): RcBackupEntity?

    @Query("DELETE FROM rc_backup WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM rc_backup WHERE accountId = :accountId")
    suspend fun clearAccount(accountId: String)
}

@Dao
interface AlertDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: AlertEntity): Long

    @Query("SELECT * FROM alerts WHERE accountId = :accountId ORDER BY createdAt DESC LIMIT 200")
    fun observe(accountId: String): Flow<List<AlertEntity>>

    @Query("SELECT COUNT(*) FROM alerts WHERE accountId = :accountId AND read = 0")
    fun unreadCount(accountId: String): Flow<Int>

    @Query("UPDATE alerts SET read = 1 WHERE accountId = :accountId")
    suspend fun markAllRead(accountId: String)

    @Query("DELETE FROM alerts WHERE accountId = :accountId")
    suspend fun clearAccount(accountId: String)
}

@Database(
    entities = [KvEntity::class, CacheEntity::class, RcBackupEntity::class, AlertEntity::class],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun kvDao(): KvDao
    abstract fun cacheDao(): CacheDao
    abstract fun rcBackupDao(): RcBackupDao
    abstract fun alertDao(): AlertDao
}

@Suppress("KotlinNoActualForExpect")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
    override fun initialize(): AppDatabase
}
