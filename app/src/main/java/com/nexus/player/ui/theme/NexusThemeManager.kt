package com.nexus.player.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.themeStore by preferencesDataStore("nexus_theme")

/** Persists the selected theme key. Split from the manager so it tests without Android. */
class ThemeStore(private val ds: DataStore<Preferences>) {
    suspend fun load(): ThemeId = ThemeId.fromKey(ds.data.first()[KEY])
    suspend fun save(id: ThemeId) { ds.edit { it[KEY] = id.key } }
    private companion object { val KEY = stringPreferencesKey("theme_id") }
}

/**
 * Selected theme as Compose snapshot state: [Hud] reads [tokens] while composing/drawing, so a change recomposes
 * only the HUD. The PlayerView/Surface is never touched and nothing is recreated.
 */
object NexusThemeManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var store: ThemeStore? = null

    /** Last persisted choice. */
    var saved by mutableStateOf(ThemeId.PROJECTION_BOOTH); private set
    /** What the HUD draws: [saved], or a focus preview of another theme. */
    var current by mutableStateOf(ThemeId.PROJECTION_BOOTH); private set

    val tokens: NexusTokens get() = NexusTokens.of(current)

    /** Call once before setContent. One small blocking read, so the first frame already uses the saved theme. */
    fun init(ctx: Context) {
        if (store != null) return
        val s = ThemeStore(ctx.applicationContext.themeStore).also { store = it }
        val id = runBlocking { runCatching { s.load() }.getOrDefault(ThemeId.PROJECTION_BOOTH) }
        saved = id; current = id
    }

    fun preview(id: ThemeId) { current = id }
    fun revert() { current = saved }
    fun select(id: ThemeId) {
        saved = id; current = id
        store?.let { s -> scope.launch { runCatching { s.save(id) } } }
    }
}
