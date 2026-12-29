package org.photocleaner.app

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
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LongArrayConverter {
    @TypeConverter
    fun toBytes(v: LongArray?): ByteArray? {
        if (v == null) return null
        val buf = ByteBuffer.allocate(v.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (l in v) buf.putLong(l)
        return buf.array()
    }

    @TypeConverter
    fun fromBytes(b: ByteArray?): LongArray? {
        if (b == null) return null
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val out = LongArray(b.size / 8)
        for (i in out.indices) out[i] = buf.getLong()
        return out
    }
}

class FloatArrayConverter {
    @TypeConverter
    fun toBytes(v: FloatArray?): ByteArray? {
        if (v == null) return null
        val buf = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (f in v) buf.putFloat(f)
        return buf.array()
    }

    @TypeConverter
    fun fromBytes(b: ByteArray?): FloatArray? {
        if (b == null) return null
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(b.size / 4)
        for (i in out.indices) out[i] = buf.getFloat()
        return out
    }
}

/** One scanned file. Persisted so a scan survives an app restart and never re-reads a file twice. */
@Entity(tableName = "items")
data class ScanItem(
    @PrimaryKey val id: Long,
    val kind: String,          // image | video | doc
    val uri: String,
    val name: String,
    val folder: String,
    val size: Long,
    val w: Int,
    val h: Int,
    val takenAt: Long,
    val modified: Long,
    val hash: Long,
    val hist: FloatArray?,
    val lum: FloatArray?,
    val quality: Double,
    val qSharp: Double,
    val qExposure: Double,
    val qResolution: Double,
    val qNoise: Double,
    val fileHash: String?,
    val durationMs: Long,
    val scanId: Long,
    val frames: LongArray? = null,
    val contentHash: String? = null,
    val docText: String? = null,
    /** 24x24 normalised luma grid, the structural signal that keeps screenshots apart. */
    val struct: FloatArray? = null,
    /** True for a screenshot or a photographed document. */
    val shot: Boolean = false
)

@Entity(tableName = "groups")
data class GroupRow(
    @PrimaryKey(autoGenerate = true) val gid: Long = 0,
    val kind: String,          // DUPLICATE | VERSION
    val bestId: Long,
    val newestId: Long,
    val memberIds: String,     // comma separated, newest first
    val bytes: Long,
    val scanId: Long
)

@Entity(tableName = "trash")
data class TrashRow(
    @PrimaryKey(autoGenerate = true) val tid: Long = 0,
    val itemId: Long,
    val uri: String,
    val name: String,
    val size: Long,
    val fileHash: String?,
    val originalPath: String?,
    val deletedAt: Long,
    val restored: Boolean = false,
    val restoredAt: Long = 0,
    val verified: Boolean = false,
    val kind: String = "image"
)

/**
 * A photo the user told us never to offer for deletion. Kept by media id, not by group: groups are
 * rebuilt on every scan and their identity changes, so a per-group exclusion was lost on the next
 * launch and the same photo came back up for deletion.
 */
@Entity(tableName = "ignored")
data class IgnoredRow(
    @PrimaryKey val itemId: Long,
    val at: Long
)

@Entity(tableName = "oplog")
data class LogRow(
    @PrimaryKey(autoGenerate = true) val lid: Long = 0,
    val at: Long,
    val action: String,
    val detail: String,
    val bytes: Long
)

@Entity(tableName = "scan_state")
data class ScanState(
    @PrimaryKey val id: Int = 1,
    val startedAt: Long,
    val finishedAt: Long,
    val scanned: Int,
    val total: Int,
    val totalBytes: Long,
    val done: Boolean
)

@Dao
interface AppDao {
    @Query("SELECT * FROM items ORDER BY modified DESC")
    suspend fun items(): List<ScanItem>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: Long): ScanItem?

    @Query("SELECT COUNT(*) FROM items")
    suspend fun itemCount(): Int

    @Query("SELECT * FROM items WHERE scanId = :scanId")
    suspend fun itemsOfScan(scanId: Long): List<ScanItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putItems(items: List<ScanItem>)

    @Query("DELETE FROM items WHERE id IN (:ids)")
    suspend fun deleteItems(ids: List<Long>)

    @Query("DELETE FROM items")
    suspend fun clearItems()

    @Query("SELECT * FROM groups ORDER BY bytes DESC")
    suspend fun groups(): List<GroupRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putGroups(groups: List<GroupRow>)

    @Query("DELETE FROM groups")
    suspend fun clearGroups()

    @Query("SELECT * FROM trash ORDER BY deletedAt DESC")
    suspend fun trash(): List<TrashRow>

    @Query("SELECT * FROM trash WHERE restored = 0 ORDER BY deletedAt DESC")
    suspend fun trashActive(): List<TrashRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTrash(rows: List<TrashRow>): List<Long>

    @Query("UPDATE trash SET restored = 1, restoredAt = :at, verified = :verified WHERE tid IN (:tids)")
    suspend fun markRestored(tids: List<Long>, at: Long, verified: Boolean)

    @Query("DELETE FROM trash WHERE tid IN (:tids)")
    suspend fun deleteTrashRows(tids: List<Long>)

    @Query("SELECT itemId FROM ignored")
    suspend fun ignoredIds(): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun ignore(rows: List<IgnoredRow>)

    @Query("DELETE FROM ignored WHERE itemId = :id")
    suspend fun unignore(id: Long)

    @Query("SELECT * FROM oplog ORDER BY at DESC LIMIT 300")
    suspend fun log(): List<LogRow>

    @Insert
    suspend fun addLog(row: LogRow)

    @Query("SELECT * FROM scan_state WHERE id = 1")
    suspend fun state(): ScanState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putState(s: ScanState)

    @Query("DELETE FROM scan_state")
    suspend fun clearState()
}

@Database(
    entities = [ScanItem::class, GroupRow::class, TrashRow::class, LogRow::class, ScanState::class, IgnoredRow::class],
    version = 5,
    exportSchema = false
)
@TypeConverters(FloatArrayConverter::class, LongArrayConverter::class)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        /** v2 adds the three sampled frame hashes used for video versions. Existing rows survive. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN frames BLOB")
            }
        }

        /** v3 stores each document's normalised text, which is what decides similarity. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN contentHash TEXT")
                db.execSQL("ALTER TABLE items ADD COLUMN docText TEXT")
            }
        }

        /**
         * v4 stores the 24x24 structure grid and the screenshot flag. Rows written before it have
         * neither, so the scanner re-analyses them once: a row is only reused when its structure is
         * already there (MediaScanner keeps that rule), which is what makes the grouping below
         * trustworthy for the whole library after the update.
         */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN struct BLOB")
                db.execSQL("ALTER TABLE items ADD COLUMN shot INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v5 keeps the photos the user excluded from deletion, so a rescan cannot offer them again. */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `ignored` (" +
                        "`itemId` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`itemId`))"
                )
            }
        }

        @Volatile
        private var instance: AppDb? = null

        fun of(ctx: Context): AppDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "photocleaner.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration()
                .build().also { instance = it }
        }
    }
}
