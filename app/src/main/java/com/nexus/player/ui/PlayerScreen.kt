package com.nexus.player.ui

import android.view.ViewGroup
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import android.os.SystemClock
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.common.text.Cue
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import android.view.View
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.tv.material3.Text
import com.nexus.player.audio.DspParams
import com.nexus.player.audio.Preset
import com.nexus.player.diag.DiagLog
import com.nexus.player.player.PictureMode
import com.nexus.player.player.PlaybackController
import com.nexus.player.player.PlayerFactory
import com.nexus.player.player.Prefs
import com.nexus.player.player.SleepTimer
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import com.nexus.player.ui.theme.NexusThemeManager
import com.nexus.player.ui.theme.ThemeId
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import com.nexus.player.player.SeekAccumulator
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class Panel { NONE, SOUND, AUDIO, SUBS, SPEED, SETTINGS }

private const val OVERLAY_TIMEOUT_MS = 5_000L
private const val HUD_TIMEOUT_MS = 1_500L
/** Horizontal swipe across the full screen width seeks this far. */
private const val SWIPE_SEEK_SPAN_MS = 120_000L

@UnstableApi
@Composable
fun PlayerScreen(c: PlaybackController, onExportDiagnostics: () -> Unit, onUploadDiagnostics: (() -> Unit)? = null, onCast: (() -> Unit)? = null) {
    val player = c.player
    var overlay by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var stats by remember { mutableStateOf(false) }
    var lastInput by remember { mutableLongStateOf(0L) }
    // OK opens the overlay; its key-up must not click the play button that grabs focus.
    var swallowCenterUp by remember { mutableStateOf(false) }
    var volumeHudAt by remember { mutableLongStateOf(0L) }
    var seekHud by remember { mutableStateOf<String?>(null) }
    var seekHudAt by remember { mutableLongStateOf(0L) }
    var seekFwd by remember { mutableStateOf(true) }
    var now by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var stallTarget by remember { mutableLongStateOf(0L) }
    val root = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val seeker = remember { SeekAccumulator() }
    var pending by remember { mutableStateOf<Long?>(null) }
    var seekJob by remember { mutableStateOf<Job?>(null) }
    var zoom by c::zoom
    var picture by remember { mutableStateOf(c.prefs.picture) }
    var sleepLeftMin by remember { mutableIntStateOf(0) }
    fun sleepMinutesLeft() = ((SleepTimer.remainingMs(SystemClock.elapsedRealtime()) + 59_999L) / 60_000L).toInt()
    var zoomHudAt by remember { mutableLongStateOf(0L) }
    var lastEdgeTapAt by remember { mutableLongStateOf(0L) }
    var lastEdgeZone by remember { mutableIntStateOf(0) }
    var brightness by remember { mutableFloatStateOf(0.5f) }
    var brightnessHudAt by remember { mutableLongStateOf(0L) }
    val window = LocalActivity.current?.window

    // Seeks are coalesced: inputs move a pending target; one real seek fires once input settles.
    fun commitSeek(afterMs: Long) {
        seekJob?.cancel()
        seekJob = scope.launch {
            delay(afterMs)
            seeker.take()?.let(c::seekTo)
            position = c.positionMs // the bar must not fall back to the pre-seek position until the next tick
            pending = null
        }
    }
    fun showTarget(t: Long, commitAfterMs: Long?) {
        pending = t
        val d = t - c.positionMs
        seekFwd = d >= 0
        seekHud = "${if (d >= 0) "+" else "−"}${kotlin.math.abs(d) / 1000}s  ▸  ${tc(t)}"
        seekHudAt = System.currentTimeMillis()
        lastInput = seekHudAt
        if (commitAfterMs != null) commitSeek(commitAfterMs) else seekJob?.cancel()
    }
    fun queueSeek(deltaMs: Long) =
        showTarget(seeker.nudge(c.positionMs, c.durationMs, deltaMs), SeekAccumulator.SETTLE_MS)
    fun scrub(t: Long, commit: Boolean) = showTarget(seeker.set(t, c.durationMs), if (commit) 0L else null)

    // 250 ms UI clock; also drives auto-hide.
    LaunchedEffect(Unit) {
        while (true) {
            val t = System.currentTimeMillis()
            // `now` is read in the body by every HUD timer: write it only while one can be live, so an idle
            // player is not recomposed 4×/s next to the video decoder. The window outlasts the timeout by 2 ticks so the HUD still hides.
            val lastHud = maxOf(volumeHudAt, brightnessHudAt, zoomHudAt, seekHudAt)
            if (now == 0L || overlay || stats || pending != null || t - lastHud < HUD_TIMEOUT_MS + 500L) now = t
            position = c.positionMs
            buffered = c.bufferedMs
            duration = c.durationMs
            c.startSprites()
            playing = c.playing
            stallTarget = c.stallResumeAheadMs
            if (SleepTimer.expire(SystemClock.elapsedRealtime())) { c.pause(); lastInput = t; overlay = true }
            sleepLeftMin = sleepMinutesLeft()
            if (overlay && panel == Panel.NONE && now - lastInput > OVERLAY_TIMEOUT_MS && c.playing) overlay = false
            delay(250)
        }
    }
    // 0 ms transitions: overlays are plain conditionals, focus moves immediately.
    LaunchedEffect(overlay) {
        if (overlay) runCatching { playFocus.requestFocus() } else { panel = Panel.NONE; runCatching { root.requestFocus() } }
    }

    fun showOverlay() { lastInput = System.currentTimeMillis(); overlay = true }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clipToBounds()
            .focusRequester(root)
            .onPreviewKeyEvent { e ->
                lastInput = System.currentTimeMillis()
                if (e.type == KeyEventType.KeyUp && swallowCenterUp &&
                    (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) { swallowCenterUp = false; return@onPreviewKeyEvent true }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (c.resumePrompt != null || c.aiSubs.prompt) return@onPreviewKeyEvent false
                // The remote's transport keys work whether or not the controls are showing.
                when (e.key) {
                    Key.MediaPlayPause -> { if (c.playing) c.pause() else c.play(); return@onPreviewKeyEvent true }
                    Key.MediaPlay -> { c.play(); return@onPreviewKeyEvent true }
                    Key.MediaPause -> { c.pause(); return@onPreviewKeyEvent true }
                    Key.MediaFastForward -> { queueSeek(c.stepMs * SeekAccumulator.multiplier(e.nativeKeyEvent.repeatCount)); return@onPreviewKeyEvent true }
                    Key.MediaRewind -> { queueSeek(-c.stepMs * SeekAccumulator.multiplier(e.nativeKeyEvent.repeatCount)); return@onPreviewKeyEvent true }
                    else -> Unit
                }
                if (overlay) {
                    if (e.key == Key.Back) { if (panel != Panel.NONE) panel = Panel.NONE else overlay = false; true } else false
                } else when (e.key) {
                    Key.DirectionUp -> { c.nudgeVolume(0.05f); volumeHudAt = System.currentTimeMillis(); true }
                    Key.DirectionDown -> { c.nudgeVolume(-0.05f); volumeHudAt = System.currentTimeMillis(); true }
                    Key.DirectionLeft, Key.DirectionRight -> {
                        val dir = if (e.key == Key.DirectionRight) 1 else -1
                        queueSeek(dir * c.stepMs * SeekAccumulator.multiplier(e.nativeKeyEvent.repeatCount)); true
                    }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Menu -> { swallowCenterUp = e.key != Key.Menu; showOverlay(); true }
                    Key.Spacebar -> { if (c.playing) c.pause() else c.play(); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        val subTypeface = remember(c.subtitleStyle.fontFile) {
            c.subtitleStyle.fontFile?.let { runCatching { android.graphics.Typeface.createFromFile(it) }.getOrNull() }
        }
        AndroidView<View>(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    this.player = player
                    // Transparent background + outline for legibility; embedded styles off so no cue draws a box.
                    runCatching {
                        subtitleView?.apply {
                            setApplyEmbeddedStyles(false)
                        }
                    }
                }
            },
            update = { v ->
                v.keepScreenOn = playing // no screen dim or Shield daydream mid-video
                (v as? PlayerView)?.resizeMode = when (picture) {
                    PictureMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    PictureMode.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    PictureMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
                val s = c.subtitleStyle
                (v as? PlayerView)?.subtitleView?.apply {
                    val edge = if (s.outline) CaptionStyleCompat.EDGE_TYPE_OUTLINE else if (s.shadow) CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW else CaptionStyleCompat.EDGE_TYPE_NONE
                    setStyle(CaptionStyleCompat(0xFFFFFFFF.toInt(), s.bgArgb, 0, edge, 0xFF000000.toInt(), subTypeface))
                    setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 1.15f * s.sizeScale)
                    setBottomPaddingFraction(s.bottomFraction)
                    if (c.aiSubs.active) setCues(c.aiSubs.cueText?.let { listOf(Cue.Builder().setText(it).build()) } ?: emptyList())
                }
            },
            // Zoom = enlarge the video surface around the centre; the root clips the overflow.
            modifier = Modifier.fillMaxSize().layout { m, cons ->
                val w = (cons.maxWidth * zoom).roundToInt()
                val h = (cons.maxHeight * zoom).roundToInt()
                val p = m.measure(Constraints.fixed(w, h))
                layout(cons.maxWidth, cons.maxHeight) { p.place((cons.maxWidth - w) / 2, (cons.maxHeight - h) / 2) }
            },
        )

        // Touch layer above video, below HUD: tap toggles overlay; double-tap outer thirds seeks, centre play/pause.
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures(
                    onTap = { o ->
                        // After an edge double-tap, further single taps on the same edge keep stepping.
                        val zone = doubleTapZone(o.x, size.width.toFloat())
                        val t = System.currentTimeMillis()
                        if (zone != 0 && zone == lastEdgeZone && t - lastEdgeTapAt < EDGE_CHAIN_MS) {
                            lastEdgeTapAt = t; queueSeek(zone * c.stepMs)
                        } else if (overlay) overlay = false else showOverlay()
                    },
                    onDoubleTap = { o ->
                        when (val zone = doubleTapZone(o.x, size.width.toFloat())) {
                            0 -> if (c.playing) c.pause() else c.play()
                            else -> { lastEdgeZone = zone; lastEdgeTapAt = System.currentTimeMillis(); queueSeek(zone * c.stepMs) }
                        }
                    },
                )
            }.pointerInput(Unit) {
                // One-finger drag (MX-style): vertical right half = volume, vertical left half = brightness, horizontal = seek.
                var axis = 0 // 0 undecided, 1 vertical, 2 horizontal
                var right = true
                var total = Offset.Zero
                var startPos = 0L
                var startVol = 0f
                var startBright = 0.5f
                fun end() { if (axis == 2) pending?.let { scrub(it, true) }; axis = 0 }
                detectDragGestures(
                    onDragStart = { o ->
                        axis = 0; total = Offset.Zero; right = o.x >= size.width / 2f
                        startPos = c.positionMs; startVol = c.dspParams.volume
                        startBright = window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
                    },
                    onDragEnd = ::end,
                    onDragCancel = ::end,
                ) { change, d ->
                    total += d
                    if (axis == 0) axis = if (kotlin.math.abs(total.y) > kotlin.math.abs(total.x)) 1 else 2
                    change.consume()
                    val now0 = System.currentTimeMillis()
                    when {
                        axis == 2 && c.durationMs > 0 -> scrub(startPos + (total.x / size.width * SWIPE_SEEK_SPAN_MS).toLong(), false)
                        axis == 1 && right -> {
                            c.updateDsp(c.dspParams.copy(volume = ((startVol - total.y / size.height * 1.5f) * 100).let { Math.round(it) / 100f }.coerceIn(0f, 2f)))
                            volumeHudAt = now0
                        }
                        axis == 1 -> {
                            brightness = (startBright - total.y / size.height * 1.5f).coerceIn(0.01f, 1f)
                            window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = brightness } }
                            brightnessHudAt = now0
                        }
                    }
                }
            }.pointerInput(Unit) {
                // Two-finger pinch: spread to zoom in (100–300 %), pinch to zoom out; snaps to 100 % near fit.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.count { it.pressed } >= 2) {
                            val f = ev.calculateZoom()
                            if (f != 1f) {
                                zoom = nextZoom(zoom, f)
                                zoomHudAt = System.currentTimeMillis()
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                    zoom = snapZoom(zoom)
                }
            },
        )

        if (stats) StatsPanel(c, position, buffered, Modifier.align(Alignment.TopStart).padding(16.dp))
        else if (overlay && NexusThemeManager.current == ThemeId.CYBER_TELEMETRY) TelemetryCards(c, position, buffered, Modifier.align(Alignment.TopStart).padding(16.dp))
        else if (overlay) Row(Modifier.align(Alignment.TopStart).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            formatBadges(c).forEach { (t, color) -> Pill(t, color) }
        }

        if (!(overlay && panel == Panel.SOUND)) Row(Modifier.align(Alignment.TopEnd).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (c.passthrough && overlay) Pill(if (c.tunneled) "TUNNELED" else "PASSTHROUGH", Hud.Amber)
            else if (overlay && (c.dspParams.preset != Preset.FLAT || c.dspParams.voiceBoostDb > 0f)) {
                Pill("${c.dspParams.preset.label()} +${fmt1(c.dspParams.voiceBoostDb)} dB", Hud.Mint)
            }
        }

        if (now - volumeHudAt < HUD_TIMEOUT_MS) {
            Column(
                Modifier.align(Alignment.CenterEnd).padding(24.dp).height(280.dp).width(56.dp).glass().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val v = c.dspParams.volume
                Text("${Math.round(v * 100)}%", style = Hud.Mono.copy(color = if (v > 1f) Hud.Amber else Hud.Mint))
                VolumeBar(v, Modifier.weight(1f))
                Text(if (c.bitstream) "MAX100" else "VOL", style = Hud.Label)
            }
        }

        if (now - brightnessHudAt < HUD_TIMEOUT_MS) {
            Text("BRIGHTNESS ${Math.round(brightness * 100)}%", style = Hud.Mono.copy(color = Hud.Amber),
                modifier = Modifier.align(Alignment.TopStart).padding(horizontal = TV_SAFE_X, vertical = TV_SAFE_Y).glass().padding(16.dp))
        }

        c.aiSubs.status?.takeIf { overlay || c.aiSubs.attention }?.let {
            Text(it, style = Hud.Mono.copy(fontSize = 12.sp, color = Hud.Muted), modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = TV_SAFE_X, vertical = TV_SAFE_Y))
        }

        if (stallTarget > 0) {
            val ahead = ((buffered - position) / 1000).coerceAtLeast(0)
            Text("Buffering, resuming at ${stallTarget / 1000} s  ·  $ahead s ready", style = Hud.Mono.copy(color = Hud.Amber), modifier = Modifier.align(Alignment.Center).glass().padding(16.dp))
        }

        c.notice?.let {
            Text(it, style = Hud.Ui.copy(color = Hud.Amber), modifier = Modifier.align(Alignment.TopCenter).padding(16.dp).glass().padding(16.dp))
        }

        if (now - zoomHudAt < HUD_TIMEOUT_MS) {
            Text("ZOOM ${Math.round(zoom * 100)}%", style = Hud.Mono, modifier = Modifier.align(Alignment.TopCenter).padding(16.dp).glass().padding(16.dp))
        }

        if (seekHud != null && (pending != null || now - seekHudAt < HUD_TIMEOUT_MS)) {
            // Thumbnails exist for local files (TrickplaySprites); everything else degrades to timecode.
            Column(Modifier.align(if (seekFwd) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = TV_SAFE_X).glass().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                c.spriteAt(pending ?: c.positionMs)?.let { Image(it.asImageBitmap(), null, Modifier.width(160.dp).height(90.dp)) }
                Text(seekHud!!, style = Hud.Mono.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
        }

        c.error?.let { err ->
            Column(Modifier.align(Alignment.Center).widthIn(max = 560.dp).glass().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PLAYBACK ERROR", style = Hud.Label.copy(color = Hud.Amber))
                Text(err, style = Hud.Mono.copy(color = Hud.TextC))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudButton(c::retry) { Text("Retry") }
                    HudButton(onExportDiagnostics) { Text("Export diagnostics") }
                }
            }
        }

        if (c.aiSubs.prompt) {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            Column(Modifier.align(Alignment.Center).widthIn(max = 560.dp).glass().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("No subtitles in this file. Generate English subtitles with AI?", style = Hud.Ui)
                Text("Runs on this device. First use downloads a ${c.aiSubs.model.sizeLabel} model. It stops itself if it cannot keep up with playback.", style = Hud.Ui.copy(color = Hud.Muted))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudButton({ c.aiSubs.request() }, Modifier.focusRequester(first)) { Text("Generate") }
                    HudButton({ c.aiSubs.dismiss(false) }) { Text("Not now") }
                    HudButton({ c.aiSubs.dismiss(true) }) { Text("Don't ask again") }
                }
            }
        }

        c.resumePrompt?.let { s ->
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
            Column(Modifier.align(Alignment.Center).glass().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Resume from ${tc(s.positionMs)}?", style = Hud.Ui)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HudButton({ c.answerResume(true) }, Modifier.focusRequester(first)) { Text("Resume") }
                    HudButton({ c.answerResume(false) }) { Text("Start over") }
                }
            }
        }

        if (overlay && panel == Panel.SOUND) {
            // Right-edge Sound drawer; bottom padding clears the transport bar.
            Column(
                Modifier.align(Alignment.TopEnd).padding(start = 16.dp, top = TV_SAFE_Y, end = TV_SAFE_X, bottom = 176.dp + TV_SAFE_Y)
                    .widthIn(max = 400.dp).fillMaxHeight().glass().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Sound", style = Hud.Title)
                    Spacer(Modifier.weight(1f))
                    Text(c.dspParams.preset.label().uppercase(), style = Hud.Mono.copy(color = if (c.bitstream) Hud.Muted else Hud.Mint))
                }
                SoundPanel(c, Modifier.weight(1f))
            }
        }

        // Minimal Cinema fades the controls out over 300 ms; other themes keep the 0 ms snap (tv-ui rule).
        AnimatedVisibility(overlay, Modifier.align(Alignment.BottomCenter), enter = EnterTransition.None, exit = NexusThemeManager.tokens.fadeOutMs.let { if (it > 0) fadeOut(tween(it)) else ExitTransition.None }) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = TV_SAFE_X, vertical = TV_SAFE_Y),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (panel != Panel.NONE && panel != Panel.SOUND) {
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth().glass().padding(16.dp)) {
                        when (panel) {
                            Panel.SOUND -> Unit
                            Panel.AUDIO -> TrackPanel(c, C.TRACK_TYPE_AUDIO)
                            Panel.SUBS -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                TrackPanel(c, C.TRACK_TYPE_TEXT)
                                HudButton({ c.aiSubs.toggle() }, selected = c.aiSubs.running) {
                                    Text(if (c.aiSubs.running) "Stop AI subtitles" else "Generate English subtitles (AI)")
                                }
                                SubtitleStylePanel(c)
                            }
                            Panel.SPEED -> SpeedPanel(c)
                            Panel.SETTINGS -> SettingsPanel(c.prefs, onExportDiagnostics, onUploadDiagnostics)
                            Panel.NONE -> Unit
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().transportSurface().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val booth = NexusThemeManager.current == ThemeId.PROJECTION_BOOTH
                    if (booth) c.request.title?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = Hud.Title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
                    }
                    NexusSeekBar(
                        pos = pending ?: position, buf = buffered, dur = duration, scrubbing = pending != null,
                        onNudge = { dir, repeat -> queueSeek(dir * c.stepMs * SeekAccumulator.multiplier(repeat)) },
                        onScrub = ::scrub,
                        speed = c.speed,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                            item { HudButton({ queueSeek(-c.stepMs) }, icon = HudIcons.Back, label = "${c.prefs.seekStepSec}s") }
                            item {
                                HudButton(
                                    { if (c.playing) c.pause() else c.play() }, Modifier.focusRequester(playFocus),
                                    icon = if (playing) HudIcons.Pause else HudIcons.Play,
                                )
                            }
                            item { HudButton({ queueSeek(c.stepMs) }, icon = HudIcons.Forward, label = "${c.prefs.seekStepSec}s") }
                            fun toggle(p: Panel) { panel = if (panel == p) Panel.NONE else p }
                            item { HudButton({ toggle(Panel.SOUND) }, selected = panel == Panel.SOUND, icon = HudIcons.Sound.takeUnless { booth }, label = "Sound") }
                            item { HudButton({ toggle(Panel.AUDIO) }, selected = panel == Panel.AUDIO, icon = HudIcons.Audio.takeUnless { booth }, label = "Audio") }
                            item { HudButton({ toggle(Panel.SUBS) }, selected = panel == Panel.SUBS, icon = HudIcons.Subs.takeUnless { booth }, label = if (booth) "Subtitles" else "Subs") }
                            item { HudButton({ toggle(Panel.SPEED) }, selected = panel == Panel.SPEED, icon = HudIcons.Speed.takeUnless { booth }, label = if (booth && c.speed == 1f) "Speed" else "${fmt2(c.speed)}×") }
                            item { HudButton({ picture = picture.next(); c.prefs.picture = picture }, label = "Picture: ${picture.label}") }
                            item {
                                HudButton(
                                    { SleepTimer.cycle(SystemClock.elapsedRealtime()); sleepLeftMin = sleepMinutesLeft() },
                                    selected = sleepLeftMin > 0, label = if (sleepLeftMin > 0) "Sleep: $sleepLeftMin min" else "Sleep: off",
                                )
                            }
                            if (zoom != 1f) item { HudButton({ zoom = 1f; zoomHudAt = System.currentTimeMillis() }) { Text("Zoom ${Math.round(zoom * 100)}% · Reset") } }
                            onCast?.let { cast -> item { HudButton(cast, icon = HudIcons.Cast, label = "Cast") } }
                            item { HudButton({ stats = !stats }, selected = stats, icon = HudIcons.Stats, label = "Stats") }
                            item { HudButton({ toggle(Panel.SETTINGS) }, selected = panel == Panel.SETTINGS, icon = HudIcons.Settings, label = "Settings") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    // Minimal Cinema: every status badge is the same subtle warm amber.
    val shown = if (NexusThemeManager.current == ThemeId.MINIMAL_CINEMA || NexusThemeManager.current == ThemeId.PROJECTION_BOOTH) Hud.Badge else color
    Text(text, style = Hud.Mono.copy(color = shown), modifier = Modifier.glass().padding(horizontal = 8.dp, vertical = 4.dp))
}

@UnstableApi
@Composable
private fun StatsPanel(c: PlaybackController, pos: Long, buf: Long, modifier: Modifier) {
    val v = c.player.videoFormat
    val a = c.player.audioFormat
    val rows = listOf(
        "ENGINE" to "Media3 · ${c.decoderName}",
        "VIDEO" to (v?.let { "${it.width}×${it.height} · ${it.sampleMimeType?.substringAfter('/')} · ${fmt3(it.frameRate)}" } ?: "—"),
        "BITRATE" to (v?.bitrate?.takeIf { it > 0 }?.let { "${fmt1(it / 1e6f)} Mbps" } ?: "—"),
        "NETWORK" to (if (c.bandwidthBps > 0) "${fmt1(c.bandwidthBps / 1e6f)} Mbps" else "—"),
        "BUFFER" to "${fmt1((buf - pos).coerceAtLeast(0) / 1000f)} s / ${c.prefs.bufferMin * 60} s",
        "AUDIO" to (a?.let { "${it.sampleMimeType?.substringAfter('/')} · ${it.channelCount} ch" + if (c.passthrough) " · passthrough" else " · PCM" } ?: "—"),
        "DISPLAY" to "${fmt3(c.displayHz)} Hz" + if (c.prefs.afr) " · AFR" else "",
        "HDR" to c.displayHdr,
    )
    Column(modifier.glass().padding(horizontal = 16.dp, vertical = 8.dp)) {
        rows.forEach { (k, value) ->
            Row { Text(k, style = Hud.Mono.copy(color = Hud.Muted), modifier = Modifier.width(88.dp)); Text(value, style = Hud.Mono) }
        }
    }
}

@UnstableApi
@Composable
private fun SoundPanel(c: PlaybackController, modifier: Modifier = Modifier) {
    val p = c.dspParams
    val locked = c.bitstream
    var explain by remember { mutableStateOf(false) }
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { HudButton({ explain = !explain }, selected = explain, label = "? Explain settings") }
        if (locked) item { Text("Bitstream passthrough active — DSP bypassed by the audio sink.", style = Hud.Ui.copy(color = Hud.Amber)) }
        else if (c.tunneled) item { Text("Tunneled — any DSP change switches to PCM.", style = Hud.Ui.copy(color = Hud.Amber)) }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Preset.entries) { pr ->
                    HudButton({ c.updateDsp(p.copy(preset = pr)) }, selected = p.preset == pr, enabled = !locked) { Text(pr.label()) }
                }
            }
        }
        item { Hint("preset", explain) }
        item {
            StepSlider("Voice Boost", p.voiceBoostDb, 0f, 12f, 0.5f, "${fmt1(p.voiceBoostDb)} dB",
                { c.updateDsp(c.dspParams.copy(voiceBoostDb = it)) }, enabled = !locked)
        }
        item { Hint("voice", explain) }
        item {
            StepSlider("Clarity", p.clarity, 0f, 1f, 0.05f, "${Math.round(p.clarity * 100)}%",
                { c.updateDsp(c.dspParams.copy(clarity = it)) }, enabled = !locked)
        }
        item { Hint("clarity", explain) }
        item {
            StepSlider("Audio delay", p.audioDelayMs.toFloat(), 0f, 500f, 10f, "+${p.audioDelayMs} ms",
                { c.updateDsp(c.dspParams.copy(audioDelayMs = it.toInt())) }, enabled = !locked)
        }
        item { Hint("delay", explain) }
        item {
            val night = p.preset == Preset.NIGHT
            HudButton({ c.updateDsp(c.dspParams.copy(preset = if (night) Preset.FLAT else Preset.NIGHT)) },
                selected = night, enabled = !locked, label = if (night) "Night mode (DRC) · on" else "Night mode (DRC) · off")
        }
        item { Hint("night", explain) }
        item { EqBars(p.eqDb, active = p.preset == Preset.CUSTOM && !locked) }
        item { Hint("eq", explain) }
        item {
            StepSlider("Volume", p.volume, 0f, 2f, 0.05f, "${Math.round(p.volume * 100)}%",
                { c.updateDsp(c.dspParams.copy(volume = it)) }, accent = if (p.volume > 1f) Hud.Amber else Hud.Mint)
        }
        item { Hint("volume", explain) }
        if (p.preset == Preset.CUSTOM) {
            items(5) { i ->
                val f = DspParams.EQ_FREQS[i]
                StepSlider(if (f >= 1000) "${(f / 1000).toInt()} kHz" else "${f.toInt()} Hz", p.eqDb[i], -12f, 12f, 1f,
                    "${if (p.eqDb[i] > 0) "+" else ""}${p.eqDb[i].toInt()} dB",
                    { v -> c.updateDsp(c.dspParams.copy(eqDb = c.dspParams.eqDb.toMutableList().also { it[i] = v })) },
                    accent = Hud.Cyan, enabled = !locked)
            }
        }
    }
}

@UnstableApi
@Composable
private fun TrackPanel(c: PlaybackController, type: Int) {
    val groups = c.tracks.groups.filter { it.type == type && it.isSupported }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (type == C.TRACK_TYPE_TEXT) {
            item {
                val off = c.trackParams.disabledTrackTypes.contains(type)
                HudButton({ c.selectTrack(type, null) }, selected = off) { Text("Off") }
            }
        }
        items(groups) { g ->
            val f = g.getTrackFormat(0)
            val label = listOfNotNull(f.label, f.language, f.sampleMimeType?.substringAfter('/'),
                f.channelCount.takeIf { it > 0 }?.let { "${it}ch" }).joinToString(" · ").ifEmpty { "Track" }
            HudButton({ c.selectTrack(type, g) }, selected = g.isSelected) { Text(label) }
        }
        if (groups.isEmpty()) item { Text("No tracks", style = Hud.Ui.copy(color = Hud.Muted)) }
    }
}

@UnstableApi
@Composable
private fun SpeedPanel(c: PlaybackController) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Prefs.SPEEDS) { s -> HudButton({ c.setSpeed(s, c.perItemSpeed) }, selected = c.speed == s) { Text("${fmt2(s)}×") } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HudButton({ c.setSpeed(c.speed, false) }, selected = !c.perItemSpeed) { Text("Global") }
            HudButton({ c.setSpeed(c.speed, true) }, selected = c.perItemSpeed) { Text("This video only") }
        }
    }
}

@UnstableApi
@Composable
internal fun SubtitleStylePanel(c: PlaybackController) {
    val s = c.subtitleStyle
    StepSlider("Sub height", s.offsetPx.toFloat(), 0f, 250f, 10f, "${s.offsetPx} px", { c.updateSubtitle(s.copy(offsetPx = it.toInt())) })
    StepSlider("Sub size", s.sizePct.toFloat(), 50f, 200f, 10f, "${s.sizePct}%", { c.updateSubtitle(s.copy(sizePct = it.toInt())) })
    StepSlider("Sub box", s.bgOpacityPct.toFloat(), 0f, 100f, 10f, "${s.bgOpacityPct}%", { c.updateSubtitle(s.copy(bgOpacityPct = it.toInt())) })
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sub edge", style = Hud.Ui, modifier = Modifier.width(112.dp))
        HudButton({ c.updateSubtitle(s.copy(outline = !s.outline)) }, selected = s.outline) { Text("Outline") }
        HudButton({ c.updateSubtitle(s.copy(shadow = !s.shadow)) }, selected = s.shadow) { Text("Shadow") }
    }
    val scope = rememberCoroutineScope()
    var fontMsg by remember { mutableStateOf<String?>(null) }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { fontMsg = if (c.importSubtitleFont(uri)) null else "Not a readable TTF/OTF font (max 20 MB)" }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sub font", style = Hud.Ui, modifier = Modifier.width(112.dp))
        HudButton({ c.clearSubtitleFont(); fontMsg = null }, selected = s.fontFile == null) { Text("Default") }
        HudButton({ runCatching { pickFont.launch(FONT_MIME_TYPES) }.onFailure { fontMsg = "No file picker on this device" } }, selected = s.fontFile != null) {
            Text(s.fontFamily ?: "Choose TTF/OTF")
        }
    }
    fontMsg?.let { Text(it, style = Hud.Ui.copy(color = Hud.Amber)) }
}

/** Font MIME types vary by file manager; octet-stream catches pickers that do not type fonts. */
private val FONT_MIME_TYPES = arrayOf("font/ttf", "font/otf", "font/sfnt", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream")


@UnstableApi
@Composable
internal fun SettingsPanel(
    prefs: Prefs,
    onExport: () -> Unit,
    onUpload: (() -> Unit)? = null,
    modifier: Modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
) {
    var step by remember { mutableIntStateOf(prefs.seekStepSec) }
    var buf by remember { mutableIntStateOf(prefs.bufferMin) }
    var par by remember { mutableStateOf(prefs.parallelDownload) }
    var disk by remember { mutableIntStateOf(prefs.diskBufferGb) }
    var tun by remember { mutableStateOf(prefs.tunneling) }
    var pass by remember { mutableStateOf(prefs.passthroughAuto) }
    var auto by remember { mutableStateOf(prefs.autoResume) }
    var afr by remember { mutableStateOf(prefs.afr) }
    var ai by remember { mutableStateOf(prefs.aiSubs) }
    var aiModel by remember { mutableIntStateOf(prefs.aiSubModel) }
    var diag by remember { mutableStateOf(DiagLog.enabled) }
    var explain by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Settings", style = Hud.Title.copy(fontSize = 24.sp))
        ThemePicker()
        HudButton({ explain = !explain }, selected = explain, label = "? Explain settings")
        SettingRow("Seek step") {
            Prefs.SEEK_STEPS.forEach { s -> HudButton({ step = s; prefs.seekStepSec = s }, selected = step == s) { Text("${s}s") } }
        }
        Hint("seek", explain)
        SettingRow("Buffer ahead") {
            Prefs.BUFFER_MINUTES.forEach { m -> HudButton({ buf = m; prefs.bufferMin = m }, selected = buf == m) { Text("$m min") } }
        }
        Hint("buffer", explain)
        SettingRow("Download") {
            HudButton({ par = false; prefs.parallelDownload = false }, selected = !par) { Text("Single") }
            HudButton({ par = true; prefs.parallelDownload = true }, selected = par) { Text("Parallel") }
        }
        Hint("parallel", explain)
        SettingRow("Disk buffer") {
            listOf(0, 2, 4).forEach { g -> HudButton({ disk = g; prefs.diskBufferGb = g }, selected = disk == g) { Text(if (g == 0) "Off" else "$g GB") } }
        }
        Hint("disk", explain)
        SettingRow("Tunneled") {
            HudButton({ tun = false; prefs.tunneling = false }, selected = !tun) { Text("Off") }
            HudButton({ tun = true; prefs.tunneling = true }, selected = tun) { Text("Auto · off when DSP on") }
        }
        Hint("tunneled", explain)
        SettingRow("Passthrough") {
            HudButton({ pass = true; prefs.passthroughAuto = true }, selected = pass) { Text("Auto") }
            HudButton({ pass = false; prefs.passthroughAuto = false }, selected = !pass) { Text("Off · PCM + DSP") }
        }
        Hint("passthrough", explain)
        SettingRow("Resume") {
            HudButton({ auto = true; prefs.autoResume = true }, selected = auto) { Text("Auto") }
            HudButton({ auto = false; prefs.autoResume = false }, selected = !auto) { Text("Ask") }
            Spacer(Modifier.width(16.dp))
            HudButton({ afr = !afr; prefs.afr = afr }, selected = afr) { Text(if (afr) "AFR on" else "AFR off") }
        }
        Hint("resume", explain)
        SettingRow("AI subtitles") {
            HudButton({ ai = false; prefs.aiSubs = false }, selected = !ai) { Text("Off") }
            HudButton({ ai = true; prefs.aiSubs = true }, selected = ai) { Text("Offer when none") }
            Spacer(Modifier.width(16.dp))
            HudButton({ aiModel = 0; prefs.aiSubModel = 0 }, selected = aiModel == 0) { Text("Tiny") }
            HudButton({ aiModel = 1; prefs.aiSubModel = 1 }, selected = aiModel == 1) { Text("Base") }
        }
        Hint("aisubs", explain)
        SettingRow("Diagnostics") {
            HudButton({ diag = !diag; DiagLog.enabled = diag; prefs.diagnostics = diag }, selected = diag) {
                Text(if (diag) "Logging on" else "Logging off")
            }
            HudButton(onExport) { Text("Export Diagnostic Package") }
            onUpload?.let { HudButton(it) { Text("Upload to GitHub") } }
        }
        Hint("diag", explain)
        UpdateRow()
    }
}

/** 5-band EQ gains, −12…+12 dB around a centre line. Dimmed unless Custom 5-Band is active. */
@Composable
private fun EqBars(db: List<Float>, active: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (active) "5-BAND EQ" else "5-BAND EQ · CUSTOM ONLY", style = Hud.Label)
        Canvas(Modifier.fillMaxWidth().height(72.dp)) {
            val slot = size.width / 5f
            val bw = slot * 0.6f
            val mid = size.height / 2
            drawLine(Hud.GlassLine, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.dp.toPx())
            db.forEachIndexed { i, g ->
                val h = (g.coerceIn(-12f, 12f) / 12f) * mid
                val top = if (h >= 0) mid - h else mid
                drawRoundRect(
                    (if (g >= 0) Hud.Cyan else Hud.Amber).copy(alpha = if (active) 1f else 0.35f),
                    Offset(i * slot + (slot - bw) / 2, top), Size(bw, kotlin.math.abs(h).coerceAtLeast(2.dp.toPx())),
                    CornerRadius(3.dp.toPx()),
                )
            }
        }
        Row {
            DspParams.EQ_FREQS.forEach { f ->
                Text(if (f >= 1000) "${(f / 1000).toInt()}k" else "${f.toInt()}", style = Hud.Mono.copy(fontSize = 11.sp, color = Hud.Muted),
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
        }
    }
}

/** Top-left format badges: resolution (+HDR), frame rate (mint), bitrate (amber). */
@UnstableApi
private fun formatBadges(c: PlaybackController): List<Pair<String, Color>> {
    val v = c.player.videoFormat ?: return emptyList()
    return listOfNotNull(
        c.player.audioFormat?.takeIf { it.sampleMimeType == "audio/eac3-joc" }?.let { (if (c.passthrough) "Atmos Passthrough" else "Atmos") to Hud.Mint },
        resolutionLabel(v.width, v.height, v.colorInfo?.colorTransfer, v.sampleMimeType)?.let { it to Hud.TextC },
        v.frameRate.takeIf { it > 0f }?.let { "${fmt3(it)} fps" to Hud.Mint },
        v.bitrate.takeIf { it > 0 }?.let { "${fmt1(it / 1e6f)} Mbps" to Hud.Amber },
    )
}

/** Width-aware so scope films (3840×1600, 1920×800) get their class label, not their letterboxed height. */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun resolutionLabel(width: Int, height: Int, transfer: Int?, mime: String?): String? {
    val res = when {
        width >= 3200 || height >= 2000 -> "4K"
        width >= 2400 || height >= 1400 -> "1440p"
        width >= 1800 || height >= 1000 -> "1080p"
        width >= 1200 || height >= 700 -> "720p"
        height > 0 -> "${height}p"
        else -> return null
    }
    val dyn = when {
        mime == "video/dolby-vision" -> " Dolby Vision"
        transfer == C.COLOR_TRANSFER_ST2084 -> " HDR10"
        transfer == C.COLOR_TRANSFER_HLG -> " HLG"
        else -> ""
    }
    return res + dyn
}

private fun Preset.label() = when (this) {
    Preset.FLAT -> "Off (Flat)"
    Preset.DIALOGUE -> "Dialogue Boost"
    Preset.VOCAL_ISOLATION -> "Vocal Isolation"
    Preset.NIGHT -> "Night Mode"
    Preset.CUSTOM -> "Custom 5-Band"
}

private const val EDGE_CHAIN_MS = 1_000L

/** Overscan-safe margins (~5 % of 1080p; 8 dp grid) so the transport bar and HUDs stay on-screen on TVs. */
private val TV_SAFE_X = 48.dp
private val TV_SAFE_Y = 32.dp

internal fun nextZoom(current: Float, factor: Float): Float = (current * factor).coerceIn(1f, 3f)

internal fun snapZoom(z: Float): Float = if (z < 1.04f) 1f else z

/** -1 = left third (back), 1 = right third (forward), 0 = centre. */
internal fun doubleTapZone(x: Float, width: Float): Int = when {
    x < width / 3f -> -1
    x > width * 2f / 3f -> 1
    else -> 0
}

/** Buffered-ahead as m:ss (or h:mm:ss); negative clamps to 0. */
internal fun aheadLabel(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

internal fun tc(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    return "%02d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}

private fun fmt1(v: Float) = "%.1f".format(v)
private fun fmt2(v: Float) = "%.2f".format(v)
private fun fmt3(v: Float) = if (v <= 0f) "—" else "%.3f".format(v)
