package com.nexus.player.diag

object DiagText {
    const val LOG_HEADING = "\n## Log\n"

    /** Fits [text] into [max] chars by dropping the oldest log lines; the header, state and last crash stay. */
    fun clip(text: String, max: Int): String {
        if (text.length <= max) return text
        val at = text.indexOf(LOG_HEADING)
        if (at < 0) return text.take(max)
        val head = text.substring(0, at + LOG_HEADING.length)
        if (head.length >= max) return head.take(max)
        return head + text.substring(head.length).takeLast(max - head.length)
    }
}
