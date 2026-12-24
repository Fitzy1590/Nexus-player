package com.nexus.player.ui.remote

import androidx.compose.ui.graphics.Color
import com.nexus.player.ui.theme.NexusThemeManager
import com.nexus.player.ui.theme.ThemeId

/** Phone remote, cast sheet colours (SPEC §24). Projection Booth (the default) is warm; other themes keep the tactical set. */
internal object RemotePalette {
    private val booth get() = NexusThemeManager.current == ThemeId.PROJECTION_BOOTH
    val Bg get() = Color(if (booth) 0xFF14100D else 0xFF0F1522)
    val Cyan get() = Color(if (booth) 0xFFF2A541 else 0xFF00F2FE)
    val Mint get() = Color(if (booth) 0xFFF2A541 else 0xFF10B981)
    val Amber get() = Color(if (booth) 0xFFFF7A59 else 0xFFF59E0B)
    val Line get() = Color(if (booth) 0x24F1E7D8 else 0x24FFFFFF)
    val Muted get() = Color(if (booth) 0xFFB5A894 else 0xFF8A94A7)
}
