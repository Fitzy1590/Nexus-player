package com.nexus.player.subs

/** Real-time factor = wall seconds spent per audio second (lower is faster; ≥ 1 cannot keep up). Stops the transcriber when it falls behind. */
class RtfGovernor(private val windowChunks: Int = 4, private val minChunks: Int = 3) {
    private val audio = ArrayDeque<Long>()
    private val wall = ArrayDeque<Long>()
    var chunks = 0; private set

    fun record(audioMs: Long, wallMs: Long) {
        audio.addLast(audioMs); wall.addLast(wallMs); chunks++
        if (audio.size > windowChunks) { audio.removeFirst(); wall.removeFirst() }
    }

    /** Recent real-time factor, or 0 before the first chunk. */
    val rtf: Float get() { val a = audio.sum(); return if (a <= 0L) 0f else wall.sum().toFloat() / a }

    /** True when it is hopeless: slower than playback over several chunks, or playback already overtook it by [OVERTAKEN_MS]. */
    fun shouldStop(playheadMs: Long, frontierMs: Long, playing: Boolean): Boolean =
        (chunks >= minChunks && rtf > 1.0f) || (chunks >= 2 && playing && playheadMs > frontierMs + OVERTAKEN_MS)

    companion object { const val OVERTAKEN_MS = 15_000L }
}
