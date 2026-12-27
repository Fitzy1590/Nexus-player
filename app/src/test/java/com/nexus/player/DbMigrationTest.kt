package com.nexus.player

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.nexus.player.data.NexusDb
import com.nexus.player.data.PlaybackState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DbMigrationTest {
    @Test fun v1RowSurvivesZoomMigration() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = app.getDatabasePath("migrate.db").apply { parentFile?.mkdirs(); delete() }
        // Exact v1 schema as Room generated it (PlaybackState before the zoom column).
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE playback_state (mediaKey TEXT NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, " +
                    "completed INTEGER NOT NULL, audioTrackId TEXT, subtitleTrackId TEXT, speed REAL, updatedAt INTEGER NOT NULL, PRIMARY KEY(mediaKey))",
            )
            db.execSQL("INSERT INTO playback_state VALUES ('k', 1234, 9000, 0, 'a1', NULL, 1.1, 77)")
            db.version = 1
        }
        val room = Room.databaseBuilder(app, NexusDb::class.java, file.path).addMigrations(NexusDb.MIGRATION_1_2, NexusDb.MIGRATION_2_3).allowMainThreadQueries().build()
        try {
            val dao = room.playbackState()
            val old = runBlocking { dao.get("k") }!!
            assertEquals(listOf(1234L, 9000L), listOf(old.positionMs, old.durationMs))
            assertEquals("a1", old.audioTrackId)
            assertNull(old.zoom)
            runBlocking { dao.upsert(old.copy(zoom = 1.5f)) }
            assertEquals(1.5f, runBlocking { dao.get("k") }!!.zoom!!, 1e-6f)
        } finally { room.close() }
    }

    @Test fun subtitlesOffIsStoredApartFromDefault() {
        assertEquals(PlaybackState.SUBS_OFF, PlaybackState.textTrackToSave(disabled = true, selectedId = null))
        assertNull(PlaybackState.textTrackToSave(disabled = false, selectedId = null))
        assertEquals("s2", PlaybackState.textTrackToSave(disabled = false, selectedId = "s2"))
    }

    @Test fun newRowsDefaultToNoZoom() =
        assertNull(PlaybackState("k", 0, 0, false, null, null, null, 0).zoom)

    @Test fun v2RowSurvivesCastDeviceMigration() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = app.getDatabasePath("migrate3.db").apply { parentFile?.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE playback_state (mediaKey TEXT NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, " +
                    "completed INTEGER NOT NULL, audioTrackId TEXT, subtitleTrackId TEXT, speed REAL, updatedAt INTEGER NOT NULL, zoom REAL, PRIMARY KEY(mediaKey))",
            )
            db.execSQL("INSERT INTO playback_state VALUES ('k', 1234, 9000, 0, NULL, NULL, NULL, 77, 1.5)")
            db.version = 2
        }
        val room = Room.databaseBuilder(app, NexusDb::class.java, file.path)
            .addMigrations(NexusDb.MIGRATION_1_2, NexusDb.MIGRATION_2_3).allowMainThreadQueries().build()
        try {
            assertEquals(1234L, runBlocking { room.playbackState().get("k") }!!.positionMs)
            val d = com.nexus.player.data.CastDeviceEntity("id1", "SHIELD", "192.168.1.5", 8942, 1L, true, "tok")
            runBlocking { room.castDevices().upsert(d) }
            assertEquals(d, runBlocking { room.castDevices().get("id1") })
            runBlocking { room.castDevices().updateAddress("id1", "192.168.1.9", 8942, "SHIELD") }
            assertEquals("192.168.1.9", runBlocking { room.castDevices().get("id1") }!!.ipAddress)
            assertEquals(true, runBlocking { room.castDevices().get("id1") }!!.isFavorite)
        } finally { room.close() }
    }
}
