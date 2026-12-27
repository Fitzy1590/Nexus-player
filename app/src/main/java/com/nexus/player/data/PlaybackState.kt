package com.nexus.player.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "playback_state")
data class PlaybackState(
    @PrimaryKey val mediaKey: String,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean,
    /** Format.id of the selected audio / text track (container-stable). Null = default selection; text may be [SUBS_OFF]. */
    val audioTrackId: String?,
    val subtitleTrackId: String?,
    /** Per-item speed override; null = use global speed. */
    val speed: Float?,
    val updatedAt: Long,
    /** Per-item video zoom (1.0–3.0); null = 100 %. Added in DB v2. */
    val zoom: Float? = null,
) {
    companion object {
        /** Stored text track id when the user turned subtitles off. */
        const val SUBS_OFF = "nexus:off"
        fun textTrackToSave(disabled: Boolean, selectedId: String?): String? = if (disabled) SUBS_OFF else selectedId
    }
}

@Dao
interface PlaybackStateDao {
    @Query("SELECT * FROM playback_state WHERE mediaKey = :key")
    suspend fun get(key: String): PlaybackState?

    @Upsert
    suspend fun upsert(state: PlaybackState)
}

@Database(entities = [PlaybackState::class, CastDeviceEntity::class], version = 3, exportSchema = false)
abstract class NexusDb : RoomDatabase() {
    abstract fun playbackState(): PlaybackStateDao
    abstract fun castDevices(): CastDeviceDao

    companion object {
        @Volatile private var instance: NexusDb? = null
        fun get(ctx: Context): NexusDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(ctx.applicationContext, NexusDb::class.java, "nexus.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
                .also { instance = it }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("ALTER TABLE playback_state ADD COLUMN zoom REAL")
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
                "CREATE TABLE IF NOT EXISTS cast_device (device_id TEXT NOT NULL, display_name TEXT NOT NULL, ip_address TEXT NOT NULL, " +
                    "port INTEGER NOT NULL, last_connected_timestamp INTEGER NOT NULL, is_favorite INTEGER NOT NULL, pair_token TEXT, PRIMARY KEY(device_id))",
            )
        }

        private val SIGNATURE = setOf("token", "access_token", "sig", "signature", "hdnts", "auth")
        private val VOLATILE = SIGNATURE + setOf("expires", "exp")
        /** Expiry stamps only on a signed URL; elsewhere `e` can be the episode number. */
        private val SIGNED_ONLY = setOf("e", "st")

        /** Drops fragment and volatile signed-URL params so token rotation maps to the same item. */
        fun keyFor(uri: String): String {
            val base = uri.substringBefore('#')
            val q = base.substringAfter('?', "")
            if (q.isEmpty()) return base
            val params = q.split('&')
            fun name(p: String) = p.substringBefore('=').lowercase()
            val drop = if (params.any { name(it) in SIGNATURE }) VOLATILE + SIGNED_ONLY else VOLATILE
            val kept = params.filter { name(it) !in drop }
            return base.substringBefore('?') + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        }

        /** Resume threshold: ignore <5 s in and treat ≥95 % as completed. */
        fun shouldResume(s: PlaybackState?): Boolean =
            s != null && !s.completed && s.positionMs > 5_000 &&
                (s.durationMs <= 0 || s.positionMs < s.durationMs * 0.95)
    }
}
