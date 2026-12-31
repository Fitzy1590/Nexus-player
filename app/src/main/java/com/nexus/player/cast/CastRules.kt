package com.nexus.player.cast

import com.nexus.player.intent.IntentParser

/** Pure rules shared by phone and TV (SPEC §24). */
object CastRules {
    const val PORT = 8942
    const val PATH = "/cast"
    const val SERVICE_TYPE = "_nexusplayer._tcp."
    const val HEADER_TOKEN = "X-Nexus-Token"
    const val HEADER_PIN = "X-Nexus-Pin"
    const val MAX_FRAME_BYTES = 64 * 1024L
    const val HEARTBEAT_MS = 1_000L
    const val MAX_SUBTITLES = 8
    const val MAX_TITLE = 200

    /** Only http(s) with a host: the TV fetches this URL itself (SPEC P5, C4). */
    fun isAllowedUrl(url: String): Boolean = runCatching {
        val u = java.net.URI(url)
        u.scheme?.lowercase() in setOf("http", "https") && !u.host.isNullOrEmpty()
    }.getOrDefault(false)

    /** Phone side: false for files on the phone and for its own loopback address, which the TV cannot reach. */
    fun isCastable(url: String): Boolean = isAllowedUrl(url) &&
        java.net.URI(url).host.lowercase().let { it != "localhost" && it != "[::1]" && it != "0.0.0.0" && !it.startsWith("127.") }

    /** A file on this phone: castable only by serving it to the TV ([FileShare]). */
    fun isLocal(url: String): Boolean = url.substringBefore(':').lowercase() in setOf("content", "file")

    fun clampSeek(targetMs: Long, durationMs: Long): Long =
        targetMs.coerceIn(0L, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)

    /** Header values may hold Authorization/cookies: log names only. */
    fun redactHeaders(h: Map<String, String>): Map<String, String> = h.mapValues { "[REDACTED]" }

    fun safeHeaders(h: Map<String, String>): Map<String, String> =
        h.filter { (k, v) -> IntentParser.isSafeHeader(k, v) }
}
