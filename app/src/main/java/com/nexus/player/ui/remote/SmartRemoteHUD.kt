package com.nexus.player.ui.remote

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.nexus.player.cast.CastSession
import com.nexus.player.cast.RemoteLogic
import com.nexus.player.ui.Hud
import com.nexus.player.ui.HudButton
import com.nexus.player.ui.HudIcons
import com.nexus.player.ui.NexusSeekBar
import kotlinx.coroutines.delay

/**
 * Phone remote for a cast in progress (SPEC §24 C3). The TV renders; this only sends commands and shows the 1 s heartbeat.
 * Double-tap the left half for −10 s, the right half for +10 s. Dragging the bar never jitters: [scrub] owns the thumb until release.
 */
@Composable
fun SmartRemoteHUD(session: CastSession, title: String, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val hb by session.heartbeat.collectAsStateWithLifecycle()
    val device by session.connected.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    var scrub by remember { mutableStateOf<Long?>(null) }
    var holdMs by remember { mutableStateOf<Long?>(null) }
    var holdUntil by remember { mutableStateOf(0L) }
    var flash by remember { mutableStateOf(0) } // -1 / +1 while the edge overlay shows
    var flashId by remember { mutableStateOf(0) }

    val pos = hb?.positionMs ?: 0L
    val dur = hb?.durationMs ?: 0L
    val shown = RemoteLogic.displayPosition(pos, scrub, holdMs, holdUntil, System.currentTimeMillis())

    val shownNow = rememberUpdatedState(shown) // read inside the gesture lambda, which is not restarted every heartbeat

    fun seekTo(ms: Long) {
        holdMs = ms; holdUntil = System.currentTimeMillis() + RemoteLogic.HOLD_MS
        session.seek(ms)
    }

    LaunchedEffect(flashId) { if (flashId != 0) { delay(550); flash = 0 } }
    val flashAlpha = animateFloatAsState(if (flash != 0) 1f else 0f, tween(if (flash != 0) 80 else 280), label = "edge")

    Box(
        modifier.fillMaxSize().background(RemotePalette.Bg).pointerInput(dur) {
            detectTapGestures(onDoubleTap = { o ->
                val z = RemoteLogic.zone(o.x, size.width.toFloat())
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                flash = z; flashId++
                seekTo(RemoteLogic.edgeTarget(shownNow.value, dur, z))
            })
        },
    ) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("CASTING TO ${device?.displayName.orEmpty().uppercase()}", style = Hud.Label.copy(color = RemotePalette.Cyan), maxLines = 1)
                    Text(title, style = Hud.Title.copy(fontSize = 22.sp), maxLines = 2)
                }
                HudButton(onStop) { Text("Stop") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                val playing = hb?.playing == true
                HudButton({ if (playing) session.pause() else session.resume() }, icon = if (playing) HudIcons.Pause else HudIcons.Play, label = if (playing) "Pause" else "Play")
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(RemoteLogic.clock(shown, dur), style = Hud.Mono.copy(fontSize = 16.sp, color = RemotePalette.Mint))
                NexusSeekBar(
                    pos = shown, buf = shown, dur = dur, scrubbing = scrub != null,
                    onNudge = { dir, _ -> seekTo(RemoteLogic.edgeTarget(shown, dur, dir)) },
                    onScrub = { t, commit -> if (commit) { scrub = null; seekTo(t) } else scrub = t },
                )
                Text("Double-tap left or right to jump 10 s. Volume keys control the TV.", style = Hud.Ui.copy(fontSize = 12.sp, color = RemotePalette.Muted))
            }
        }
        // Edge overlay: sits on the tapped half, fades out; no glow, no blur.
        Row(Modifier.fillMaxSize().graphicsLayer { alpha = flashAlpha.value }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (flash < 0) EdgeLabel(HudIcons.Back, "−10 s")
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (flash > 0) EdgeLabel(HudIcons.Forward, "+10 s")
            }
        }
    }
}

@Composable
private fun EdgeLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = text, tint = RemotePalette.Cyan)
        Text(text, style = Hud.Mono.copy(fontSize = 20.sp, color = RemotePalette.Cyan))
    }
}
