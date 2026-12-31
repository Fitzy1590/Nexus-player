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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.layout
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
import kotlinx.coroutines.delay
import com.nexus.player.player.endsAtMs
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
 * One continuous track, MX Player style: remaining (dim) -> buffered-ahead extends out of the same bar from the
 * playhead to the buffer edge (buffer colour) -> played (accent) on top, with a taller tick at the edge. [cy] is the
 * track's centre; [u] scales dp sizes, [focus] is 0..1.
 */
internal fun DrawScope.drawNexusBar(t: NexusTokens, x0: Float, w: Float, cy: Float, p: Float, b: Float, focus: Float, u: Float) {
    val h = (t.trackRest.toPx() + (t.trackFocus.toPx() - t.trackRest.toPx()) * focus) * u
    val r = CornerRadius(h / 2)
    val top = cy - h / 2
    val px = x0 + w * p
    val bx = x0 + w * b
    if (t.handle == HandleStyle.BLOCK) {
        // Projection Booth: solid square track, so the buffered part reads clearly.
        drawRect(t.track, Offset(x0, top), Size(w, h))
        if (b > p) drawRect(t.buffer, Offset(px, top), Size(bx - px, h))
        if (p > 0f) drawRect(t.accent, Offset(x0, top), Size(px - x0, h))
        val hw = (3f + focus) * density * u
        drawRect(t.text, Offset(px - hw / 2, cy - h * 1.2f), Size(hw, h * 2.4f))
        return
    }
    drawRoundRect(t.track, Offset(x0, top), Size(w, h), r)
    if (b > p) drawRoundRect(t.buffer.copy(alpha = 0.7f), Offset(px, top), Size(bx - px, h), r)
    if (p > 0f) {
        val end = px.coerceAtLeast(x0 + 1f)
        drawRoundRect(
            if (t.handle == HandleStyle.DOT) SolidColor(t.accent) else Brush.horizontalGradient(listOf(t.accent.copy(alpha = 0.6f), t.accent), x0, end),
            Offset(x0, top), Size(px - x0, h), r,
        )
    }
    // Edge tick: where the buffered data ends, a little taller than the bar.
    if (b > p && b < 1f) {
        val tw = 3f * density * u
        drawRoundRect(t.buffer, Offset(bx - tw / 2, cy - h * 0.9f), Size(tw, h * 1.8f), CornerRadius(tw / 2))
    }
    // Handle.
    when (t.handle) {
        HandleStyle.BLOCK -> Unit // drawn above
        HandleStyle.DOT -> drawCircle(t.text, (5f + 2.5f * focus) * density * u, Offset(px, cy))
        // Fake glow: two translucent halos instead of a blur.
        HandleStyle.GLOW -> {
            val core = (7f + 2f * focus) * density * u
            drawCircle(t.accent.copy(alpha = 0.12f), core * 3.0f, Offset(px, cy))
            drawCircle(t.accent.copy(alpha = 0.25f), core * 1.9f, Offset(px, cy))
            drawCircle(t.text, core, Offset(px, cy))
        }
        HandleStyle.NOTCH -> {
            val nw = (4f + focus) * density * u
            val nh = (22f + 8f * focus) * density * u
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NexusSeekBar(
    pos: Long, buf: Long, dur: Long, scrubbing: Boolean,
    onNudge: (Int, Int) -> Unit, onScrub: (Long, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    speed: Float = 1f,
) {
    val t = NexusThemeManager.tokens
    val clock = android.text.format.DateFormat.getTimeFormat(androidx.compose.ui.platform.LocalContext.current)
    var focused by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val (pf, bf) = SeekMath.fractions(pos, buf, dur)
    // Entrance: the fills grow in from 0 once when the controls appear, then follow playback.
    var entered by remember { mutableStateOf(false) }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true; delay(600); settled = true }
    val posA = animateFloatAsState(if (entered) pf else 0f, if (!settled) tween(500, easing = FastOutSlowInEasing) else tween(if (scrubbing) 80 else 280, easing = LinearEasing), label = "pos")
    val bufA = animateFloatAsState(if (entered) bf else 0f, tween(if (settled) 450 else 700, easing = FastOutSlowInEasing), label = "buf")
    val focusA = animateFloatAsState(if (focused) 1f else 0f, tween(140), label = "focus")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // Wraps to two lines on a narrow (portrait) screen instead of squeezing one side to a character per line.
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = INSET_DP.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(tc(pos), style = Hud.Num.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = if (scrubbing) Hud.Amber else Hud.TextC))
                Text("  /  ${tc(dur)}", style = Hud.Num.copy(fontSize = 14.sp, color = Hud.Muted), modifier = Modifier.padding(bottom = 2.dp))
            }
            Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
                Text("−${tc((dur - pos).coerceAtLeast(0))}", style = Hud.Num.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold))
                val ends = endsAtMs(System.currentTimeMillis(), pos, dur, speed)
                Text(if (ends == null) " left" else " left · ends ${clock.format(java.util.Date(ends))}", style = Hud.Num.copy(fontSize = 14.sp, color = Hud.Muted), modifier = Modifier.padding(bottom = 2.dp))
            }
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .border(if (focused) 3.dp else 0.dp, if (focused) Hud.Focus else Color.Transparent, Hud.Shape)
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
                        // A cancelled drag must still commit, or the scrub preview stays stuck.
                        onDragCancel = { if (dur > 0) onScrub(SeekMath.timeAt(dragX, size.width, INSET_DP * density, dur), true) },
                    ) { change, _ -> dragX = change.position.x; if (dur > 0) onScrub(SeekMath.timeAt(dragX, size.width, INSET_DP * density, dur), false) }
                },
        ) {
            val inset = INSET_DP.dp.toPx()
            drawNexusBar(t, inset, size.width - 2 * inset, size.height * 0.5f, posA.value, bufA.value, focusA.value, 1f)
        }
        // Buffer label rides under the edge marker; it moves with the animated edge (layout phase only).
        if (dur > 0) Box(
            Modifier.fillMaxWidth().layout { m, cons ->
                val pl = m.measure(cons.copy(minWidth = 0, minHeight = 0))
                val inset = INSET_DP.dp.roundToPx()
                val x = (inset + (cons.maxWidth - 2 * inset) * bufA.value - pl.width / 2f).toInt().coerceIn(inset, (cons.maxWidth - inset - pl.width).coerceAtLeast(inset))
                layout(cons.maxWidth, pl.height) { pl.place(x, 0) }
            },
        ) { BufferChip(pos, buf, dur) }
    }
}

/** "+2:14 ahead · to 00:14:48"; amber when under 10 s ahead, "fully buffered" at the end. */
@Composable
private fun BufferChip(pos: Long, buf: Long, dur: Long) {
    val t = NexusThemeManager.tokens
    val state = SeekMath.bufferState(pos, buf, dur)
    val color = if (state == SeekMath.Buffer.LOW) Hud.Amber else t.buffer
    val text = if (state == SeekMath.Buffer.FULL) "fully buffered" else "+${aheadLabel(buf - pos)} ahead · to ${tc(buf)}"
    Text(
        text, maxLines = 1, style = Hud.Num.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = color),
        modifier = Modifier.background(Color(0x66000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

private const val INSET_DP = 8
