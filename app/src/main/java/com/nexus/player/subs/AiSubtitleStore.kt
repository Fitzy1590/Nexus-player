package com.nexus.player.subs

data class Seg(val startMs: Long, val endMs: Long, val text: String)

/** Transcribed segments plus the time ranges already covered; text format is one tab-separated line per segment. Thread-safe. */
class AiSubtitleStore {
    private val segs = ArrayList<Seg>()
    private val ranges = ArrayList<LongArray>() // [start, end], sorted, merged

    @Synchronized fun add(newSegs: List<Seg>, coveredFrom: Long, coveredTo: Long) {
        for (s in newSegs) {
            if (segs.none { it.startMs == s.startMs && it.text == s.text }) segs.add(s)
        }
        segs.sortBy { it.startMs }
        if (coveredTo > coveredFrom) addRange(coveredFrom, coveredTo)
    }

    private fun addRange(from: Long, to: Long) {
        ranges.add(longArrayOf(from, to))
        ranges.sortBy { it[0] }
        val merged = ArrayList<LongArray>()
        for (r in ranges) {
            val last = merged.lastOrNull()
            if (last != null && r[0] <= last[1] + GAP_MS) last[1] = maxOf(last[1], r[1]) else merged.add(longArrayOf(r[0], r[1]))
        }
        ranges.clear(); ranges.addAll(merged)
    }

    private fun snapshot(): Pair<List<Seg>, List<LongArray>> = synchronized(this) { segs.toList() to ranges.map { it.copyOf() } }

    fun mergeFrom(other: AiSubtitleStore) {
        val (s, r) = other.snapshot()
        synchronized(this) {
            for (x in s) if (segs.none { it.startMs == x.startMs && it.text == x.text }) segs.add(x)
            segs.sortBy { it.startMs }
            r.forEach { addRange(it[0], it[1]) }
        }
    }

    /** Text to show at [posMs], or null. */
    @Synchronized fun cueAt(posMs: Long): String? {
        var lo = 0; var hi = segs.size - 1; var best = -1
        while (lo <= hi) { val mid = (lo + hi) ushr 1; if (segs[mid].startMs <= posMs) { best = mid; lo = mid + 1 } else hi = mid - 1 }
        // Segments can overlap slightly; check a few before the best hit.
        var i = best
        while (i >= 0 && i > best - 3) { if (posMs < segs[i].endMs + HOLD_MS) return segs[i].text; i-- }
        return null
    }

    /** First time at or after [posMs] that is not yet covered. */
    @Synchronized fun nextUncovered(posMs: Long): Long {
        val r = ranges.firstOrNull { posMs >= it[0] && posMs < it[1] } ?: return posMs
        return r[1]
    }

    @Synchronized fun isCovered(posMs: Long): Boolean = ranges.any { posMs >= it[0] && posMs < it[1] }
    val segmentCount: Int @Synchronized get() = segs.size
    val isEmpty: Boolean @Synchronized get() = segs.isEmpty() && ranges.isEmpty()

    @Synchronized fun serialize(): String = buildString {
        append(HEADER).append('\n')
        append("#ranges ").append(ranges.joinToString(",") { "${it[0]}-${it[1]}" }).append('\n')
        for (s in segs) append(s.startMs).append('\t').append(s.endMs).append('\t').append(s.text).append('\n')
    }

    companion object {
        const val HEADER = "#nexus-ai-subs 1"
        const val HOLD_MS = 150L
        const val GAP_MS = 500L

        fun parse(text: String): AiSubtitleStore? {
            val lines = text.lineSequence().toList()
            if (lines.firstOrNull() != HEADER) return null
            val st = AiSubtitleStore()
            for (l in lines.drop(1)) {
                if (l.startsWith("#ranges ")) {
                    l.removePrefix("#ranges ").split(',').filter { it.isNotBlank() }.forEach {
                        val p = it.split('-'); val a = p.getOrNull(0)?.toLongOrNull(); val b = p.getOrNull(1)?.toLongOrNull()
                        if (a != null && b != null) st.addRange(a, b)
                    }
                } else if (l.isNotBlank() && !l.startsWith("#")) {
                    val p = l.split('\t', limit = 3)
                    val a = p.getOrNull(0)?.toLongOrNull(); val b = p.getOrNull(1)?.toLongOrNull(); val t = p.getOrNull(2)
                    if (a != null && b != null && !t.isNullOrBlank()) st.segs.add(Seg(a, b, t))
                }
            }
            st.segs.sortBy { it.startMs }
            return st
        }

        private val tagOnly = Regex("""^[\[(*♪].*[\])*♪]$""")

        /** Whisper output → displayable segments: strips [BLANK_AUDIO]/(music) style tags, blank lines and runs of ≥3 identical lines; shifts by [offsetMs]. */
        fun clean(raw: List<String>, offsetMs: Long): List<Seg> {
            val out = ArrayList<Seg>()
            var run = 0
            for (line in raw) {
                val p = line.split('\u0001', limit = 3)
                val t0 = p.getOrNull(0)?.toLongOrNull() ?: continue
                val t1 = p.getOrNull(1)?.toLongOrNull() ?: continue
                val text = (p.getOrNull(2) ?: "").replace('\t', ' ').replace('\n', ' ').trim()
                if (text.isBlank() || tagOnly.matches(text) || t1 <= t0) continue
                run = if (out.lastOrNull()?.text == text) run + 1 else 0
                if (run >= 2) continue
                out.add(Seg(t0 + offsetMs, t1 + offsetMs, text))
            }
            return out
        }
    }
}
