package com.nexus.player.cast

import com.nexus.player.intent.SubtitleRef
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Phone → TV commands. */
sealed interface CastCommand {
    data class Play(
        val streamUrl: String,
        val headers: Map<String, String>,
        val startPositionMs: Long,
        val audioTrackId: String?,
        val subtitles: List<SubtitleRef>,
        val title: String? = null,
    ) : CastCommand {
        /** Never print headers. */
        override fun toString() = "Play(url=$streamUrl, headers=${CastRules.redactHeaders(headers)}, start=$startPositionMs)"
    }
    data class Seek(val positionMs: Long) : CastCommand
    /** Software-gain step, e.g. +0.05 (SPEC P4). */
    data class Volume(val delta: Float) : CastCommand
    data object Pause : CastCommand
    data object Resume : CastCommand
}

/** TV → phone, every [CastRules.HEARTBEAT_MS]. */
data class Heartbeat(val positionMs: Long, val durationMs: Long, val playing: Boolean)

object CastCodec {
    fun encode(c: CastCommand): String = JSONObject().apply {
        when (c) {
            is CastCommand.Play -> {
                put("action", "CAST_PLAY"); put("stream_url", c.streamUrl)
                put("headers", JSONObject(c.headers)); put("start_position_ms", c.startPositionMs)
                c.audioTrackId?.let { put("audio_track_id", it) }
                c.title?.let { put("title", it) }
                put("subtitles", JSONArray(c.subtitles.map { JSONObject().put("uri", it.uri).put("name", it.name ?: JSONObject.NULL) }))
            }
            is CastCommand.Seek -> { put("action", "SEEK"); put("position_ms", c.positionMs) }
            is CastCommand.Volume -> { put("action", "VOLUME"); put("delta", c.delta.toDouble()) }
            CastCommand.Pause -> put("action", "PAUSE")
            CastCommand.Resume -> put("action", "RESUME")
        }
    }.toString()

    fun encode(h: Heartbeat): String =
        JSONObject().put("action", "HEARTBEAT").put("position_ms", h.positionMs).put("duration_ms", h.durationMs).put("playing", h.playing).toString()

    fun encodePaired(token: String): String = JSONObject().put("action", "PAIRED").put("token", token).toString()

    /** Null for malformed JSON, unknown action, or a rejected URL: callers ignore and log. */
    fun decode(text: String): CastCommand? = try {
        val o = JSONObject(text)
        when (o.optString("action")) {
            "CAST_PLAY" -> {
                val url = o.optString("stream_url")
                if (!CastRules.isAllowedUrl(url)) null else CastCommand.Play(
                    url,
                    CastRules.safeHeaders(o.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } }.orEmpty()),
                    o.optLong("start_position_ms", 0).coerceAtLeast(0),
                    o.optString("audio_track_id").takeIf { it.isNotEmpty() },
                    subs(o.optJSONArray("subtitles")),
                    o.optString("title").take(CastRules.MAX_TITLE).takeIf { it.isNotBlank() },
                )
            }
            "SEEK" -> if (o.has("position_ms")) CastCommand.Seek(o.optLong("position_ms").coerceAtLeast(0)) else null
            "VOLUME" -> o.optDouble("delta").toFloat().takeIf { it.isFinite() }?.let { CastCommand.Volume(it.coerceIn(-1f, 1f)) } // NaN passes coerceIn and would mute
            "PAUSE" -> CastCommand.Pause
            "RESUME" -> CastCommand.Resume
            else -> null
        }
    } catch (_: JSONException) { null }

    fun decodeHeartbeat(text: String): Heartbeat? = try {
        val o = JSONObject(text)
        if (o.optString("action") == "HEARTBEAT") Heartbeat(o.optLong("position_ms"), o.optLong("duration_ms"), o.optBoolean("playing")) else null
    } catch (_: JSONException) { null }

    fun decodePaired(text: String): String? = try {
        JSONObject(text).takeIf { it.optString("action") == "PAIRED" }?.optString("token")?.takeIf { it.isNotEmpty() }
    } catch (_: JSONException) { null }

    private fun subs(a: JSONArray?): List<SubtitleRef> =
        (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
            .filter { CastRules.isAllowedUrl(it.optString("uri")) }
            .take(CastRules.MAX_SUBTITLES)
            .map { SubtitleRef(it.optString("uri"), it.optString("name").takeIf { n -> n.isNotEmpty() }) }
}
