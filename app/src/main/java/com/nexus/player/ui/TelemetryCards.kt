package com.nexus.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Text
import com.nexus.player.player.PlaybackController

/**
 * Cyberpunk Telemetry status cards. Every value is read from the player or the device (format, buffer position,
 * measured bandwidth, display mode, DSP params); anything the engine cannot report shows "—", nothing is simulated.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun TelemetryCards(c: PlaybackController, pos: Long, buf: Long, modifier: Modifier = Modifier) {
    val v = c.player.videoFormat
    val a = c.player.audioFormat
    val video = v?.let { resolutionLabel(it.width, it.height, it.colorInfo?.colorTransfer, it.sampleMimeType) } ?: "—"
    val fps = v?.frameRate?.takeIf { it > 0f }?.let { "%.3f fps".format(it) } ?: "—"
    val mbps = v?.bitrate?.takeIf { it > 0 }?.let { "%.1f Mbps".format(it / 1e6f) } ?: "—"
    val net = if (c.bandwidthBps > 0) "net %.1f Mbps".format(c.bandwidthBps / 1e6f) else "net —"
    val audio = a?.let { "${it.sampleMimeType?.substringAfter('/')} · ${it.channelCount} ch" } ?: "—"
    val route = if (c.passthrough) (if (c.tunneled) "tunneled" else "passthrough") else "PCM"
    val speech = c.dspParams.voiceBoostDb.takeIf { it > 0f }?.let { " · speech +%.1f dB".format(it) } ?: ""
    val cards = listOf(
        Triple("VIDEO", video, "$fps · $mbps"),
        Triple("BUFFER", "+${aheadLabel(buf - pos)} ahead", "cap ${c.prefs.bufferMin} min · $net"),
        Triple("DISPLAY", "%.3f Hz".format(c.displayHz), if (c.prefs.afr) "AFR on" else "AFR off"),
        Triple("AUDIO", audio, route + speech),
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        cards.forEach { (k, main, sub) ->
            Column(Modifier.widthIn(min = 120.dp).glass().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(k, style = Hud.Label.copy(fontSize = 11.sp))
                Text(main, style = Hud.Num.copy(fontSize = 15.sp, color = Hud.Accent), maxLines = 1)
                Text(sub, style = Hud.Num.copy(fontSize = 12.sp, color = Hud.Muted), maxLines = 1)
            }
        }
    }
}
