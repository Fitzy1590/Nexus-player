package com.nexus.player.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nexus.player.ui.theme.NexusThemeManager
import com.nexus.player.ui.theme.NexusTokens
import com.nexus.player.ui.theme.ThemeId

/**
 * Four preview cards. D-pad: Left/Right moves, focus previews the theme live (1.05× scale, 3 dp cyan ring), OK keeps
 * it. Leaving the grid or closing Settings without OK restores the saved theme.
 */
@Composable
internal fun ThemePicker(modifier: Modifier = Modifier) {
    val saved = NexusThemeManager.saved
    DisposableEffect(Unit) { onDispose { NexusThemeManager.revert() } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("THEME", style = Hud.Label)
        val perRow = if (LocalConfiguration.current.screenWidthDp < NARROW_DP) 2 else ThemeId.entries.size
        Column(
            Modifier.fillMaxWidth().padding(8.dp).onFocusChanged { if (!it.hasFocus) NexusThemeManager.revert() },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ThemeId.entries.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { id -> ThemeCard(id, selected = id == saved, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(id: ThemeId, selected: Boolean, modifier: Modifier) {
    val p = NexusTokens.of(id)
    var focused by remember { mutableStateOf(false) }
    val scale = animateFloatAsState(if (focused) Hud.FOCUS_SCALE else 1f, tween(120), label = "cardScale")
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier
            .heightIn(min = 44.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) NexusThemeManager.preview(id) }
            .onKeyEvent {
                if (it.type == KeyEventType.KeyDown && (it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter)) {
                    NexusThemeManager.select(id); true
                } else false
            }
            .focusable()
            .pointerInput(id) { detectTapGestures { NexusThemeManager.select(id) } },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape)
                .border(
                    if (focused) 3.dp else 1.dp,
                    if (focused) Hud.Focus else if (selected) Hud.Selected else Hud.GlassLine, shape,
                ),
        ) {
            ThemePreview(p, Modifier.matchParentSize())
            if (selected) Text(
                "ACTIVE", style = Hud.Label.copy(color = Hud.TextC, fontSize = 11.sp),
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Hud.Selected.copy(alpha = 0.85f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Text(
            id.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp),
            style = TextStyle(fontFamily = p.ui, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Hud.TextC),
        )
    }
}

/** A mini player frame drawn with the theme's own tokens, so the card shows what the HUD will look like. */
@Composable
private fun ThemePreview(t: NexusTokens, modifier: Modifier) {
    Canvas(modifier) {
        val u = size.width / 400f // 1.0 = 400-px-wide card
        drawRect(Brush.verticalGradient(listOf(Color(0xFF24384D), Color(0xFF0A0F18))))
        drawCircle(Color(0x33FFB86B), 46f * u, Offset(size.width * 0.72f, size.height * 0.30f))
        val pad = 18f * u
        val barH = 78f * u
        val top = size.height - barH - pad
        if (t.scrim) {
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)), size.height * 0.45f, size.height))
        } else {
            val r = CornerRadius(t.corner.toPx().coerceAtMost(14f) * u * 2)
            drawRoundRect(Brush.verticalGradient(listOf(t.fillTop, t.fill), top, top + barH), Offset(pad, top), Size(size.width - 2 * pad, barH), r)
            if (t.edgeWidth.value > 0f) drawRoundRect(
                Brush.linearGradient(listOf(t.edgeA, t.edgeB), Offset(pad, top), Offset(size.width - pad, top + barH)),
                Offset(pad, top), Size(size.width - 2 * pad, barH), r, style = Stroke(2f * u),
            )
        }
        // Status badge (top-left).
        drawRoundRect(t.badge.copy(alpha = 0.85f), Offset(pad, pad), Size(54f * u, 12f * u), CornerRadius(6f * u))
        if (t.id == ThemeId.CYBER_TELEMETRY) drawRoundRect(t.buffer.copy(alpha = 0.85f), Offset(pad + 62f * u, pad), Size(54f * u, 12f * u), CornerRadius(2f * u))
        // Times above, the real bar renderer in the middle (scaled so a 220 dp card shows true dp sizes, x1.6 to read
        // on a small card), buffer label under the edge marker.
        drawRoundRect(t.text.copy(alpha = 0.9f), Offset(pad * 2, top + barH * 0.10f), Size(54f * u, 8f * u), CornerRadius(4f * u))
        drawRoundRect(t.text.copy(alpha = 0.6f), Offset(size.width - pad * 2 - 44f * u, top + barH * 0.10f), Size(44f * u, 8f * u), CornerRadius(4f * u))
        drawNexusBar(t, pad * 2, size.width - pad * 4, top + barH * 0.42f, 0.38f, 0.66f, 0f, size.width / (density * 220f) * 1.6f)
        drawRoundRect(t.buffer.copy(alpha = 0.9f), Offset(pad * 2 + (size.width - pad * 4) * 0.66f - 38f * u, top + barH * 0.82f), Size(76f * u, 8f * u), CornerRadius(4f * u))
    }
}
