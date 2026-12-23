package com.nexus.player.diag

object Redactor {
    private const val R = "[REDACTED]"
    /** A cookie header is a `;` list and Digest auth is a `,` list: take every pair, not only the first. */
    private val cookiePairs = Regex("(?i)\\b((?:set-)?cookie\\s*:\\s*)[^;\\s]*(?:;[ \\t]*[^;=\\s]+(?:=[^;\\s]*)?)*")
    private val digest = Regex("(?i)\\b(digest)[ \\t]+(?:[\\w-]+=(?:\"[^\"]*\"|[^,\\s]*)(?:,[ \\t]*)?)+")
    private val headerLine = Regex(
        "(?i)\\b(authorization|proxy-authorization|cookie|set-cookie|x-api-key|api-key|swid|espn_s2)(\\s*[:=]\\s*)([^\\r\\n,;&]+)",
    )
    private val queryParam = Regex(
        "(?i)([?&](?:[\\w-]*(?:token|secret|password|signature)|api_key|apikey|key|sig|auth|pass)=)([^&#\\s]+)",
    )
    private val bearer = Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]+")
    private val userInfo = Regex("(?i)(\\b[a-z][a-z0-9+.-]*://)[^/@\\s]+@")

    /** Long opaque path segments (addon configs / base64 JSON embed debrid API keys in the URL path). */
    private val opaqueSegment = Regex("(?<=/)[A-Za-z0-9_=-]{32,}(?=[/?#\\s]|$)")

    fun redact(s: String): String = s
        .replace(opaqueSegment, R)
        .replace(cookiePairs) { "${it.groupValues[1]}$R" }
        .replace(digest) { "${it.groupValues[1]} $R" }
        .replace(headerLine) { "${it.groupValues[1]}${it.groupValues[2]}$R" }
        .replace(bearer) { "${it.groupValues[1]} $R" }
        .replace(queryParam) { "${it.groupValues[1]}$R" }
        .replace(userInfo) { "${it.groupValues[1]}$R@" }
}
