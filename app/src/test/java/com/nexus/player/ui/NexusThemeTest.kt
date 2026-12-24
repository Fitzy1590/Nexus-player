package com.nexus.player.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.compose.ui.graphics.Color
import com.nexus.player.ui.SeekMath.Buffer
import com.nexus.player.ui.theme.NexusTokens
import com.nexus.player.ui.theme.ThemeId
import com.nexus.player.ui.theme.ThemeStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusThemeTest {
    @Test fun unknownOrMissingKeyFallsBackToMinimalCinema() {
        assertEquals(ThemeId.PROJECTION_BOOTH, ThemeId.fromKey(null))
        assertEquals(ThemeId.PROJECTION_BOOTH, ThemeId.fromKey("theme-nope"))
        ThemeId.entries.forEach { assertEquals(it, ThemeId.fromKey(it.key)) }
    }

    @Test fun specKeysAreStable() {
        assertEquals(
            listOf("theme-projection-booth", "theme-minimal-cinema", "theme-glassmorphism", "theme-obsidian-hud", "theme-cyber-telemetry"),
            ThemeId.entries.map { it.key },
        )
    }

    @Test fun everyThemeHasTokensAndOnlyMinimalFades() {
        ThemeId.entries.forEach { assertEquals(it, NexusTokens.of(it).id) }
        assertEquals(300, NexusTokens.of(ThemeId.MINIMAL_CINEMA).fadeOutMs)
        ThemeId.entries.filter { it != ThemeId.MINIMAL_CINEMA }.forEach { assertEquals(0, NexusTokens.of(it).fadeOutMs) }
    }

    @Test fun obsidianUsesSpecColours() {
        val o = NexusTokens.of(ThemeId.OBSIDIAN_HUD)
        assertEquals(Color(0xFF00F2FE), o.accent)
        assertEquals(Color(0xFF10B981), o.buffer)
        assertNotEquals(o.accent, o.buffer)
    }

    @Test fun themePersistsAcrossLoads() = runBlocking {
        val f = File.createTempFile("theme", ".preferences_pb").also { it.delete(); it.deleteOnExit() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val store = ThemeStore(PreferenceDataStoreFactory.create(scope = scope) { f })
            assertEquals(ThemeId.PROJECTION_BOOTH, store.load())
            store.save(ThemeId.CYBER_TELEMETRY)
            assertEquals(ThemeId.CYBER_TELEMETRY, store.load())
        } finally { scope.cancel() }
    }

    @Test fun seekFractionsClampAndKeepBufferAheadOfPlayhead() {
        assertEquals(0f to 0f, SeekMath.fractions(10, 20, 0))
        val (p, b) = SeekMath.fractions(500, 200, 1000) // buffer edge reported behind the playhead
        assertEquals(0.5f, p, 1e-6f); assertEquals(0.5f, b, 1e-6f)
        val (p2, b2) = SeekMath.fractions(2000, 5000, 1000)
        assertEquals(1f, p2, 1e-6f); assertEquals(1f, b2, 1e-6f)
    }

    @Test fun bufferState() {
        assertEquals(Buffer.LOW, SeekMath.bufferState(60_000, 65_000, 3_600_000))
        assertEquals(Buffer.OK, SeekMath.bufferState(60_000, 90_000, 3_600_000))
        assertEquals(Buffer.FULL, SeekMath.bufferState(3_500_000, 3_599_500, 3_600_000))
    }

    @Test fun timeAtHonoursInsetAndClamps() {
        assertEquals(0L, SeekMath.timeAt(0f, 1000, 10f, 1_000_000))
        assertEquals(1_000_000L, SeekMath.timeAt(2000f, 1000, 10f, 1_000_000))
        assertEquals(500_000L, SeekMath.timeAt(500f, 1000, 10f, 1_000_000))
        assertTrue(SeekMath.timeAt(300f, 1000, 10f, 1_000_000) in 290_000..296_000)
    }
}
