package com.nexus.player.ui

import androidx.compose.foundation.layout.padding
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Plain-language help for every Sound/Settings control; shown under each control when "Explain" is on. */
object Explainers {
    val text: Map<String, String> = mapOf(
        "preset" to "Sound character. Dialogue Boost lifts speech and keeps bass; Vocal Isolation cuts what differs between left and right (music, effects) so centred voices stand out; Night Mode squeezes loud scenes; Custom uses the 5-band EQ.",
        "voice" to "Extra 0–12 dB on the speech range (about 2 kHz) on top of the preset. Bass is topped up so voices do not sound thin. Higher = louder dialogue, but also louder hiss.",
        "clarity" to "0–100 %. Cuts rumble below 80 Hz, adds up to +4 dB at 3.2 kHz where consonants live, softens harsh S sounds, and gently evens out loud and quiet lines. Start at 40 %.",
        "delay" to "0–500 ms. Plays the sound later so it lines up with the picture (Bluetooth speakers and soundbars often run late the other way, so try small steps). Sound only: no effect on passthrough audio. The last moments of a file can be cut off while this is on.",
        "night" to "Dynamic range control: turns down loud peaks and lifts quiet parts so you can hear speech at low volume without waking anyone.",
        "eq" to "Bars show the gains you set for 60 Hz, 250 Hz, 1 kHz, 4 kHz and 12 kHz. They are settings, not a live spectrum. Only active in Custom 5-Band.",
        "volume" to "Software volume 0–200 %. Above 100 % the signal is boosted, and a limiter at −1 dBFS stops clipping. Very loud sources may sound compressed.",
        "seek" to "How far the on-screen back/forward buttons and Left/Right keys jump. Holding a key speeds up.",
        "buffer" to "How much video is downloaded ahead of the playhead (a ceiling; device memory can cap it sooner). The mint segment on the seek bar and “+m:ss ahead” show what is ready.",
        "parallel" to "Parallel downloads a large file over several connections, which can fill the buffer faster when the server slows each one down. Some servers limit connections; playback then drops back to one. Applies next playback.",
        "disk" to "Keeps downloading ahead onto the device's storage, so long read-ahead fits and jumps within it need no new request. For large files; it writes a lot to storage. Applies next playback.",
        "tunneled" to "Hands decoding and audio sync to the TV hardware. Can reduce stutter on some boxes, but it bypasses all sound processing, so it stays off while any DSP is on. Applies next playback.",
        "passthrough" to "Auto sends Dolby/DTS bitstreams untouched to your receiver (no DSP). Off decodes to PCM so Voice Boost, Clarity and EQ work. Applies next playback.",
        "resume" to "Auto continues from where you stopped; Ask shows a prompt. AFR switches the TV to the video's frame rate for smoother motion.",
        "aisubs" to "Off by default. When a file has no subtitle track, offers to write English subtitles on this device (a one-time 75 MB Tiny or 142 MB Base model download, then it works offline). It transcribes ahead of the picture on a background thread, shows its speed (under 1.00× keeps up), and stops itself if it falls behind. English speech only. Costs extra data on streams, as the audio is read a second time.",
        "diag" to "Logs seeks, buffering and errors on demand (secrets are redacted). Send to GitHub posts the report in one press; without it (or if sending fails) the report is saved to Downloads.",
    )
}

@Composable
internal fun Hint(key: String, show: Boolean) {
    if (show) Text(Explainers.text.getValue(key), style = Hud.Ui.copy(color = Hud.Muted), modifier = Modifier.padding(bottom = 4.dp))
}
