package com.nexus.player.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nexus.player.ui.theme.HandleStyle
import com.nexus.player.ui.theme.NexusThemeManager
import com.nexus.player.ui.theme.NexusTokens

/** Pure geometry/state for the seek bar; unit-tested. */
internal object SeekMath {
    const val LOW_AHEAD_MS = 10_000L
    const val FULL_SLACK_MS = 1_000L

    enum class Buffer { OK, LOW, FULL }

    /** Playhead and buffered-edge fractions of the duration, clamped; the edge is never behind the playhead. */
    fun fractions(posMs: Long, bufMs: Long, durMs: Long): Pair<Float, Float> {
        if (durMs <= 0) return 0f to 0f
        val p = (posMs.toFloat() / durMs).coerceIn(0f, 1f)
        val b = (bufMs.toFloat() / durMs).coerceIn(p, 1f)
        return p to b
    }

    fun bufferState(posMs: Long, bufMs: Long, durMs: Long): Buffer = when {
        durMs > 0 && bufMs >= durMs - FULL_SLACK_MS -> Buffer.FULL
        bufMs - posMs < LOW_AHEAD_MS -> Buffer.LOW
        else -> Buffer.OK
    }

    /** Tap/drag x → time, with [inset] px of dead space each side so the ends are reachable. */
    fun timeAt(x: Float, widthPx: Int, insetPx: Float, durMs: Long): Long {
        val w = (widthPx - 2 * insetPx).coerceAtLeast(1f)
        return (((x - insetPx) / w).coerceIn(0f, 1f) * durMs).toLong()
    }
}

/**
 * Draws one themed bar into the current [DrawScope]; shared by the live seek bar and the theme-card previews.
 * Layers back to front: track, everything buffered (faint), buffered-ahead of the playhead (strong) with an edge cap,
 * progress, handle. [u] scales dp-based sizes (1 = dp as px), [focus] 0..1.
 */
internal fun DrawScope.drawNexusBar(t: NexusTokens, x0: Float, w: Float, cy: Float, p: Float, b: Float, focus: Float, u: Float) {
    val h = (t.trackRest.toPx() + (t.trackFocus.toPx() - t.trackRest.toPx()) * focus) * u
    val r = CornerRadius(h / 2)
    val top = cy - h / 2
    val px = x0 + w * p
    val bx = x0 + w * b
    drawRoundRect(t.track, Offset(x0, top), Size(w, h), r)
    if (b > 0f) drawRoundRect(t.buffer.copy(alpha = 0.22f), Offset(x0, top), Size(bx - x0, h), r)
    if (b > p) {
        drawRoundRect(t.buffer.copy(alpha = 0.65f), Offset(px, top), Size(bx - px, h), r)
        // Edge cap: where the buffered data ends.
        drawRoundRect(t.buffer, Offset(bx - 1.5f * u, cy - h * 1.1f), Size(3f * u, h * 2.2f), CornerRadius(1.5f * u))
    }
    if (p > 0f) {
        val brush = if (t.handle == HandleStyle.DOT) null else Brush.horizontalGradient(listOf(t.accent.copy(alpha = 0.55f), t.accent), x0, px.coerceAtLeast(x0 + 1f))
        if (brush != null) drawRoundRect(brush, Offset(x0, top), Size(px - x0, h), r)
        else drawRoundRect(t.accent, Offset(x0, top), Size(px - x0, h), r)
    }
    when (t.handle) {
        HandleStyle.DOT -> drawCircle(t.text, (3.5f + 2.5f * focus) * u, Offset(px, cy))
        // Fake glow: two translucent halos instead of a blur.
        HandleStyle.GLOW -> {
            val core = (6f + 2f * focus) * u
            drawCircle(t.accent.copy(alpha = 0.10f), core * 3.2f, Offset(px, cy))
            drawCircle(t.accent.copy(alpha = 0.20f), core * 2f, Offset(px, cy))
            drawCircle(t.text, core, Offset(px, cy))
        }
        HandleStyle.NOTCH -> {
            val nw = (3f + focus) * u
            val nh = (16f + 8f * focus) * u
            drawRoundRect(t.accent.copy(alpha = 0.35f), Offset(px - nw * 1.2f, cy - nh / 2 - 2 * u), Size(nw * 2.4f, nh + 4 * u), CornerRadius(nw))
            drawRoundRect(t.text, Offset(px - nw / 2, cy - nh / 2), Size(nw, nh), CornerRadius(nw / 2))
        }
    }
}

/**
 * Focusable + touch seek bar with its time readout: elapsed / total on the left, remaining on the right, and in the
 * middle how much is buffered ahead and up to where. D-pad Left/Right steps (hold accelerates); tap jumps; drag
 * scrubs and commits on release. Position and buffer edge glide between the 250 ms samples; both are read in the
 * draw phase, so animating never recomposes.
 */
@Composable
internal fun NexusSeekBar(
    pos: Long, buf: Long, dur: Long, scrubbing: Boolean,
    onNudge: (Int, Int) -> Unit, onScrub: (Long, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = NexusThemeManager.tokens
    var focused by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val (pf, bf) = SeekMath.fractions(pos, buf, dur)
    val posA = animateFloatAsState(pf, tween(if (scrubbing) 80 else 280, easing = LinearEasing), label = "pos")
    val bufA = animateFloatAsState(bf, tween(450, easing = FastOutSlowInEasing), label = "buf")
    val focusA = animateFloatAsState(if (focused) 1f else 0f, tween(140), label = "focus")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .border(if (focused) 3.dp else 0.dp, if (focused) Hud.Cyan else Color.Transparent, Hud.Shape)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent {
                    if (it.type != KeyEventType.KeyDown || dur <= 0) return@onKeyEvent false
                    when (it.key) {
                        Key.DirectionLeft -> { onNudge(-1, it.nativeKeyEvent.repeatCount); true }
                        Key.DirectionRight -> { onNudge(1, it.nativeKeyEvent.repeatCount); true }
                        else -> false
                    }
                }
                .focusable()
                .pointerInput(dur) { detectTapGestures { if (dur > 0) onScrub(SeekMath.timeAt(it.x, size.width, INSET_DP * density, dur), true) } }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragX = it.x },
                        onDragEnd = { if (dur > 0) onScrub(SeekMath.timeAt(dragX, size.width, INSET_DP * density, dur), true) },
                    ) { change, _ -> dragX = change.position.x; if (dur > 0) onScrub(SeekMath.timeAt(dragX, size.width, INSET_DP * density, dur), false) }
                },
        ) {
            val inset = INSET_DP.dp.toPx()
            drawNexusBar(t, inset, size.width - 2 * inset, size.height / 2, posA.value, bufA.value, focusA.value, 1f)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = INSET_DP.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text(tc(pos), style = Hud.Num.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (scrubbing) Hud.Amber else Hud.TextC))
                Text("  /  ${tc(dur)}", style = Hud.Num.copy(fontSize = 14.sp, color = Hud.Muted), modifier = Modifier.padding(bottom = 2.dp))
            }
            if (dur > 0) BufferChip(pos, buf, dur)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
                Text("−${tc((dur - pos).coerceAtLeast(0))}", style = Hud.Num.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold))
                Text(" left", style = Hud.Num.copy(fontSize = 14.sp, color = Hud.Muted), modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

/** "● +2:14 ahead · to 00:14:48"; amber when under 10 s ahead, "fully buffered" at the end. */
@Composable
private fun BufferChip(pos: Long, buf: Long, dur: Long) {
    val t = NexusThemeManager.tokens
    val state = SeekMath.bufferState(pos, buf, dur)
    val color = if (state == SeekMath.Buffer.LOW) Hud.Amber else t.buffer
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        val text = if (state == SeekMath.Buffer.FULL) "fully buffered"
        else "+${aheadLabel(buf - pos)} ahead · to ${tc(buf)}"
        Text(text, style = Hud.Num.copy(fontSize = 14.sp, color = color))
    }
}

private const val INSET_DP = 10
