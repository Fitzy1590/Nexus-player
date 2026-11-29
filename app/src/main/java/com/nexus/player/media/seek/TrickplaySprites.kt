package com.nexus.player.media.seek

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import com.nexus.player.diag.DiagLog
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.Executors

/**
 * Background keyframe thumbnails for scrub preview, local files only (file/content): sampling a remote
 * stream would open one extra connection per frame and compete with playback for bandwidth.
 * [COUNT] frames at [W]×[H] ≈ 3.5 MB total, generated on a min-priority thread.
 */
class TrickplaySprites(private val ctx: Context, private val uri: Uri, private val durationMs: Long) {
    private val frames = arrayOfNulls<Bitmap>(COUNT)
    /** Compose-observed counter: bumps as frames arrive so the preview refreshes. */
    private var ready by mutableIntStateOf(0)
    @Volatile private var released = false
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "trickplay").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }

    fun start() = worker.execute(::generate)

    fun release() {
        released = true
        worker.shutdownNow()
    }

    fun frameAt(ms: Long): Bitmap? {
        ready // subscribe
        val i = nearest(indexFor(ms, durationMs, COUNT), COUNT) { frames[it] != null } ?: return null
        return frames[i]
    }

    private fun generate() {
        val r = MediaMetadataRetriever()
        val t0 = android.os.SystemClock.elapsedRealtime()
        try {
            r.setDataSource(ctx, uri)
            for (i in 0 until COUNT) {
                if (released) return
                val t = timeUs(i, durationMs, COUNT)
                val b = if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, H)
                else r.getFrameAtTime(t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, W, H, true).also { _ -> it.recycle() } }
                if (b != null) { frames[i] = b; ready++ }
            }
        } catch (_: Exception) {
            // Unreadable source: preview stays timecode-only.
        } finally {
            DiagLog.log("sprites") { "frames=${frames.count { it != null }}/$COUNT ms=${android.os.SystemClock.elapsedRealtime() - t0}" }
            runCatching { r.release() }
        }
    }

    companion object {
        const val COUNT = 60
        const val W = 160
        const val H = 90

        fun indexFor(ms: Long, durationMs: Long, count: Int): Int =
            if (durationMs <= 0) 0 else ((ms.coerceIn(0, durationMs) * count) / durationMs).toInt().coerceIn(0, count - 1)

        /** Centre of bucket [i], in microseconds. */
        fun timeUs(i: Int, durationMs: Long, count: Int): Long = durationMs * (2L * i + 1) / (2L * count) * 1000

        /** Closest index to [idx] that [has] a frame, or null. */
        fun nearest(idx: Int, count: Int, has: (Int) -> Boolean): Int? {
            for (d in 0 until count) {
                if (idx - d >= 0 && has(idx - d)) return idx - d
                if (idx + d < count && has(idx + d)) return idx + d
            }
            return null
        }
    }
}
