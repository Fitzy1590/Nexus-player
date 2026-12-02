package com.nexus.player.media

/** Turns mpv's level-style `eof-reached` into one event per end of file; re-arms when it clears (seek back). */
class EofLatch {
    private var seen = false
    /** True only on the poll where [ended] first becomes true. */
    fun update(ended: Boolean): Boolean {
        val fire = ended && !seen
        seen = ended
        return fire
    }
}
