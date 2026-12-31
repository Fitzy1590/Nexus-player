package com.nexus.player

import com.nexus.player.ui.theme.NexusFonts
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.nexus.player.cast.CastBus
import com.nexus.player.cast.CastCommand
import com.nexus.player.cast.CastRules
import com.nexus.player.cast.CastSession
import com.nexus.player.cast.RemoteLogic
import com.nexus.player.ui.cast.CastSheet
import com.nexus.player.ui.remote.SmartRemoteHUD
import com.nexus.player.cast.Heartbeat
import com.nexus.player.diag.CrashLog
import com.nexus.player.diag.DiagLog
import com.nexus.player.intent.IntentParser
import com.nexus.player.intent.StreamRequest
import com.nexus.player.player.PlaybackController
import com.nexus.player.player.Prefs
import com.nexus.player.ui.Hud
import com.nexus.player.ui.HudButton
import com.nexus.player.ui.PlayerScreen
import com.nexus.player.ui.SettingsPanel
import com.nexus.player.ui.UpdateRow
import com.nexus.player.update.Updater
import com.nexus.player.ui.glass

@UnstableApi
class MainActivity : ComponentActivity() {
    private var controller by mutableStateOf<PlaybackController?>(null)
    private var completed = false
    private val castLazy = lazy { CastSession(this, lifecycleScope) }
    private val cast by castLazy
    private var castSheet by mutableStateOf(false)

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) playNew(StreamRequest(uri.toString(), null, null, emptyMap()))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        com.nexus.player.share.ShareShortcut.publish(this)
        DiagLog.enabled = Prefs(this).diagnostics
        com.nexus.player.ui.theme.NexusThemeManager.init(this)
        IntentParser.parse(intent)?.let(::play)
        // TV only: the phone never runs the receiver (SPEC §24).
        if (isTv())
            runCatching { startForegroundService(Intent(this, com.nexus.player.service.ShieldCastDaemon::class.java)) }
        // Keep the caller's result current, so an exit that skips finish() (task removed, system finish) still reports progress.
        lifecycleScope.launch { while (true) { delay(RESULT_HEARTBEAT_MS); reportResult() } }
        lifecycleScope.launch { // SPEC §24: TV heartbeat + remote commands from the phone
            while (true) {
                CastBus.heartbeat = controller?.let { Heartbeat(it.positionMs, it.durationMs, it.playing) }
                delay(CastRules.HEARTBEAT_MS)
            }
        }
        lifecycleScope.launch {
            CastBus.commands.collect { cmd ->
                val c = controller ?: return@collect
                when (cmd) {
                    is CastCommand.Seek -> c.seekTo(CastRules.clampSeek(cmd.positionMs, c.durationMs))
                    is CastCommand.Volume -> c.nudgeVolume(cmd.delta)
                    CastCommand.Pause -> c.pause()
                    CastCommand.Resume -> c.play()
                    is CastCommand.Play -> Unit // handled by the daemon via VIEW intent
                }
            }
        }
        setContent {
            NexusFonts {
                val c = controller
                val casting by cast.casting.collectAsStateWithLifecycle()
                if (c != null && casting) {
                    // Leaving the app must not end the cast: a phone file is served from this process.
                    BackHandler { moveTaskToBack(true) }
                    val shared by cast.castTitle.collectAsStateWithLifecycle()
                    SmartRemoteHUD(cast, shared ?: c.request.title ?: android.net.Uri.parse(c.request.uri).host.orEmpty(), onStop = { cast.stop() })
                }
                // Keyed on the controller: a new VIEW intent must rebuild the video surface, gestures and UI clock for the new player.
                else if (c != null) key(c) {
                    PlayerScreen(c, onExportDiagnostics = { exportDiagnostics(c) }, onUploadDiagnostics = { com.nexus.player.diag.GithubUpload.upload(this, c.diagnosticState()) },
                        onCast = if (isTv()) null else ({
                            if (canCast(c.request.uri)) castSheet = true
                            else android.widget.Toast.makeText(this, "This link only works on this phone, so the TV can't open it.", android.widget.Toast.LENGTH_LONG).show()
                        }))
                }
                else Home { openDocument.launch(arrayOf("video/*", "audio/*")) }
                if (castSheet && c != null) CastSheet(cast, onDismiss = { castSheet = false }, onConnected = { castSheet = false; c.pause(); cast.cast(c.request, c.positionMs) })
            }
        }
    }

    private fun isTv() = getSystemService(android.app.UiModeManager::class.java).currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION

    /** While casting, the phone's volume keys drive the TV's software gain instead of the phone (SPEC §24). */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (cast.casting.value && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            cast.volume(if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) RemoteLogic.VOLUME_STEP else -RemoteLogic.VOLUME_STEP)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IntentParser.parse(intent)?.let(::playNew)
    }

    /** A video opened while casting goes to the TV too; it must not start unseen behind the remote. */
    private fun playNew(req: StreamRequest) {
        play(req)
        if (!castLazy.isInitialized() || !cast.casting.value) return
        if (canCast(req.uri)) { controller?.pause(); cast.cast(req, req.startPositionMs) }
        else cast.stop()
    }

    private fun canCast(uri: String) = CastRules.isCastable(uri) || CastRules.isLocal(uri)

    private fun play(req: StreamRequest) {
        controller?.release()
        completed = false
        reapedRequest = null // a new video replaces one waiting to be rebuilt in onStart
        controller = PlaybackController(this, req, onCompleted = {
            // Episode finished: hand control (and the "watched" result) back to the launching app.
            completed = true
            if (req.external) finish()
        }).also { it.start() }
    }

    private fun exportDiagnostics(c: PlaybackController) {
        saveDiag(this, c.diagnosticState())
    }

    /** Every exit path (Back, completion) reports progress to the caller if it asked for a result. */
    override fun finish() {
        reportResult()
        super.finish()
    }

    private fun reportResult() {
        controller?.takeIf { it.request.external }?.let { setResult(RESULT_OK, it.resultIntent(completed)) }
    }

    private var reapedRequest: StreamRequest? = null

    override fun onStart() {
        super.onStart()
        com.nexus.player.media.MemoryReaper.cancel(this)
        // Reaped while backgrounded: rebuild the player; Room resume restores the position.
        reapedRequest?.let { reapedRequest = null; play(it); controller?.pause() } // come back paused, as an unreaped player does
    }

    override fun onStop() {
        super.onStop()
        controller?.let { it.pause(); it.save() }
        com.nexus.player.media.MemoryReaper.onReap = {
            // Rebuild where playback was, not at the caller's original start position.
            controller?.let { reapedRequest = it.request.copy(startPositionMs = it.positionMs); it.release() }
            controller = null
        }
        com.nexus.player.media.MemoryReaper.schedule(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        controller?.onTrimMemory(level)
    }

    override fun onDestroy() {
        com.nexus.player.media.MemoryReaper.onReap = null
        controller?.release()
        controller = null
        if (castLazy.isInitialized()) cast.release()
        super.onDestroy()
    }
}

private const val RESULT_HEARTBEAT_MS = 5_000L

private fun saveDiag(ctx: android.content.Context, state: String) {
    val msg = runCatching { "Saved to ${DiagLog.saveLocal(ctx, state)}" }
        .getOrElse { "Save failed: ${it.javaClass.simpleName}" }
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
}

@UnstableApi
@Composable
private fun Home(onOpen: () -> Unit) {
    val focus = remember { FocusRequester() }
    val ctx = LocalContext.current
    var settings by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() }; Updater.check(ctx, force = false) }
    Box(Modifier.fillMaxSize().background(Hud.Obsidian), contentAlignment = Alignment.Center) {
        Column(Modifier.glass().verticalScroll(rememberScrollState()).padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("NEXUS PLAYER", style = Hud.Label.copy(color = Hud.Cyan))
            Text("Open a stream from Stremio, Nuvio, a browser or a file manager.", style = Hud.Ui.copy(fontSize = 18.sp))
            val castPin by CastBus.pin.collectAsStateWithLifecycle()
            castPin?.let { Text("CAST PIN  $it", style = Hud.Mono.copy(fontSize = 16.sp, color = Hud.Cyan)) }
            HudButton(onOpen, Modifier.focusRequester(focus)) { Text("Open local file") }
            if (castPin != null) CastOpenRow()
            HudButton({ settings = !settings }, selected = settings) { Text("Settings") }
            var crash by remember { mutableStateOf(CrashLog.read(ctx)) }
            crash?.let { c ->
                Text("LAST CRASH", style = Hud.Label.copy(color = Hud.Amber))
                Text(c.lines().take(6).joinToString("\n"), style = Hud.Mono.copy(fontSize = 12.sp), maxLines = 6)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudButton({ ctx.startActivity(Intent.createChooser(DiagLog.export(ctx, c), "Export Crash Report")) }) { Text("Export crash") }
                    HudButton({ CrashLog.clear(ctx); crash = null }) { Text("Clear") }
                }
            }
            if (settings) SettingsPanel(Prefs(ctx), {
                saveDiag(ctx, "home screen (no active playback)")
            }, { (ctx as? android.app.Activity)?.let { com.nexus.player.diag.GithubUpload.upload(it, "home screen (no active playback)") } }, Modifier)
            else UpdateRow()
        }
    }
}

/** TV only: a cast can open Nexus from the background only with "display over other apps" (SPEC §36 4B). Hidden once allowed. */
@Composable
private fun CastOpenRow() {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(ctx)) }
    var noScreen by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = android.provider.Settings.canDrawOverlays(ctx)
        onPauseOrDispose { }
    }
    if (allowed) return
    Text("To let a cast open Nexus when it is closed, allow \"Display over other apps\".", style = Hud.Ui)
    HudButton({
        val i = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
        noScreen = runCatching { ctx.startActivity(i) }.isFailure
    }) { Text("Allow casts to open Nexus") }
    if (noScreen) Text("This TV has no screen for it. From a computer: adb shell appops set ${ctx.packageName} SYSTEM_ALERT_WINDOW allow", style = Hud.Ui.copy(color = Hud.Amber))
}
