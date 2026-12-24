package com.nexus.player.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nexus.player.R

enum class ThemeId(val key: String, val label: String, val tagline: String) {
    PROJECTION_BOOTH("theme-projection-booth", "Projection Booth", "Warm cinema, serif titles"),
    MINIMAL_CINEMA("theme-minimal-cinema", "Minimalist Cinema", "Just the picture"),
    GLASSMORPHISM("theme-glassmorphism", "Frosted Glassmorphism", "Layered glass cards"),
    OBSIDIAN_HUD("theme-obsidian-hud", "Tactical Obsidian HUD", "Mono timecodes, cyan line"),
    CYBER_TELEMETRY("theme-cyber-telemetry", "Cyberpunk Telemetry", "Live stream stats");

    companion object {
        /** Unknown or missing key → the default, Projection Booth. */
        fun fromKey(key: String?): ThemeId = entries.firstOrNull { it.key == key } ?: PROJECTION_BOOTH
    }
}

enum class HandleStyle { DOT, GLOW, NOTCH, BLOCK }

/**
 * Everything that differs between themes. Android 11 (Shield TV 2019) has no backdrop blur, so "glass" is a
 * translucent fill + lighter top layer + gradient edge light — no RenderEffect, no offscreen layers.
 */
@Immutable
class NexusTokens(
    val id: ThemeId,
    val fill: Color, val fillTop: Color, val edgeA: Color, val edgeB: Color, val edgeWidth: Dp,
    val text: Color, val muted: Color, val accent: Color, val buffer: Color, val badge: Color, val selected: Color, val track: Color,
    val corner: Dp, val pill: Boolean, val trackRest: Dp, val trackFocus: Dp, val handle: HandleStyle,
    /** Minimal: bottom bar is a bare gradient scrim, not a card. */
    val scrim: Boolean,
    val ui: FontFamily, val num: FontFamily,
    /** Overlay fade-out; 0 = snap (tv-ui rule), Minimal Cinema asks for 300 ms. */
    val fadeOutMs: Int,
    /** Display face for headings and the video title; defaults to [ui]. */
    val title: FontFamily = ui,
) {
    companion object {
        private fun family(r400: Int, r600: Int) = FontFamily(Font(r400), Font(r600, FontWeight.SemiBold))
        private val manrope = family(R.font.manrope_400, R.font.manrope_600)
        private val jakarta = family(R.font.jakarta_400, R.font.jakarta_600)
        private val mono = family(R.font.jetbrains_mono_400, R.font.jetbrains_mono_600)
        private val chakra = family(R.font.chakra_petch_400, R.font.chakra_petch_600)

        /** One serif for every word and number in Projection Booth (SPEC §32); digits are fixed-width. */
        private val frauncesText = family(R.font.fraunces_text_400, R.font.fraunces_text_600)
        private val projection = NexusTokens(
            ThemeId.PROJECTION_BOOTH,
            fill = Color(0xF214100D), fillTop = Color(0xF214100D), edgeA = Color.Transparent, edgeB = Color.Transparent, edgeWidth = 0.dp,
            text = Color(0xFFF1E7D8), muted = Color(0xFFB5A894), accent = Color(0xFFF2A541), buffer = Color(0xFFB4532A),
            badge = Color(0xFFF2A541), selected = Color(0xFFF2A541), track = Color(0x33F1E7D8),
            corner = 4.dp, pill = false, trackRest = 6.dp, trackFocus = 8.dp, handle = HandleStyle.BLOCK,
            scrim = true, ui = frauncesText, num = frauncesText, fadeOutMs = 0,
            title = FontFamily(Font(R.font.fraunces_600, FontWeight.SemiBold)),
        )
        private val minimal = NexusTokens(
            ThemeId.MINIMAL_CINEMA,
            fill = Color(0xD9000000), fillTop = Color(0xD9000000), edgeA = Color.Transparent, edgeB = Color.Transparent, edgeWidth = 0.dp,
            text = Color(0xFFF4F1EC), muted = Color(0xFFB0A89C), accent = Color(0xFFFFFFFF), buffer = Color(0xFFE8A33D),
            badge = Color(0xFFE8A33D), selected = Color(0xFFE8A33D), track = Color(0x40FFFFFF),
            corner = 8.dp, pill = false, trackRest = 4.dp, trackFocus = 6.dp, handle = HandleStyle.DOT,
            scrim = true, ui = manrope, num = manrope, fadeOutMs = 300,
        )
        private val glass = NexusTokens(
            ThemeId.GLASSMORPHISM,
            fill = Color(0xA60F141E), fillTop = Color(0xB82A3550), edgeA = Color(0x8000F2FE), edgeB = Color(0x80818CF8), edgeWidth = 1.dp,
            text = Color(0xFFEAF2FF), muted = Color(0xFF9AABC4), accent = Color(0xFF67E8F9), buffer = Color(0xFF818CF8),
            badge = Color(0xFFA5B4FC), selected = Color(0xFF6366F1), track = Color(0x29FFFFFF),
            corner = 16.dp, pill = true, trackRest = 6.dp, trackFocus = 8.dp, handle = HandleStyle.GLOW,
            scrim = false, ui = jakarta, num = jakarta, fadeOutMs = 0,
        )
        private val obsidian = NexusTokens(
            ThemeId.OBSIDIAN_HUD,
            fill = Color(0xE60B0E14), fillTop = Color(0xE60B0E14), edgeA = Color(0x4000F2FE), edgeB = Color(0x4000F2FE), edgeWidth = 1.dp,
            text = Color(0xFFE6EDF3), muted = Color(0xFF8B98A9), accent = Color(0xFF00F2FE), buffer = Color(0xFF10B981),
            badge = Color(0xFFF59E0B), selected = Color(0xFF7C3AED), track = Color(0x1AFFFFFF),
            corner = 4.dp, pill = false, trackRest = 6.dp, trackFocus = 8.dp, handle = HandleStyle.NOTCH,
            scrim = false, ui = mono, num = mono, fadeOutMs = 0,
        )
        private val cyber = NexusTokens(
            ThemeId.CYBER_TELEMETRY,
            fill = Color(0xF005030F), fillTop = Color(0xF0140A24), edgeA = Color(0xAAFF2BD6), edgeB = Color(0xAA00F2FE), edgeWidth = 1.dp,
            text = Color(0xFFF3E8FF), muted = Color(0xFF9A8CB8), accent = Color(0xFFFF2BD6), buffer = Color(0xFF00F2FE),
            badge = Color(0xFF00F2FE), selected = Color(0xFFFF2BD6), track = Color(0x24FFFFFF),
            corner = 2.dp, pill = false, trackRest = 6.dp, trackFocus = 8.dp, handle = HandleStyle.NOTCH,
            scrim = false, ui = chakra, num = mono, fadeOutMs = 0,
        )

        fun of(id: ThemeId): NexusTokens = when (id) {
            ThemeId.PROJECTION_BOOTH -> projection
            ThemeId.MINIMAL_CINEMA -> minimal
            ThemeId.GLASSMORPHISM -> glass
            ThemeId.OBSIDIAN_HUD -> obsidian
            ThemeId.CYBER_TELEMETRY -> cyber
        }
    }
}
