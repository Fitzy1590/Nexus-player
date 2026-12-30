package com.nexus.player.player

/** How the picture fills the screen. TV remotes cannot pinch, so this is their way to crop black bars. */
enum class PictureMode(val label: String) {
    FIT("Fit"), CROP("Crop"), STRETCH("Stretch");

    fun next(): PictureMode = entries[(ordinal + 1) % entries.size]
}

/**
 * Process-wide so it survives the next episode (each one arrives as a new intent).
 * Times are `SystemClock.elapsedRealtime`, which keeps counting while the device sleeps.
 */
object SleepTimer {
    val MINUTES = listOf(0, 15, 30, 60, 90)
    private var deadlineMs = 0L

    /** The chosen length in minutes; 0 is off. */
    var minutes = 0
        private set

    fun cycle(nowMs: Long): Int {
        minutes = MINUTES[(MINUTES.indexOf(minutes) + 1) % MINUTES.size]
        deadlineMs = nowMs + minutes * 60_000L
        return minutes
    }

    fun remainingMs(nowMs: Long): Long = if (minutes == 0) 0L else (deadlineMs - nowMs).coerceAtLeast(0L)

    /** True exactly once, when the deadline passes; the timer then switches itself off. */
    fun expire(nowMs: Long): Boolean {
        if (minutes == 0 || nowMs < deadlineMs) return false
        minutes = 0
        return true
    }
}

/** Wall-clock time the video will finish at this speed; null when the length is unknown (live). */
fun endsAtMs(wallNowMs: Long, positionMs: Long, durationMs: Long, speed: Float): Long? =
    if (durationMs <= 0 || speed <= 0f) null else wallNowMs + ((durationMs - positionMs).coerceAtLeast(0L) / speed).toLong()
