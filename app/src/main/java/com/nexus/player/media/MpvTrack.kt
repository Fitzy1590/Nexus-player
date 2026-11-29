package com.nexus.player.media

/** One entry of mpv's `track-list`. [type] is mpv's own: "video", "audio" or "sub". */
data class MpvTrack(val id: Int, val type: String, val label: String, val selected: Boolean) {
    companion object {
        fun label(title: String?, lang: String?, codec: String?, channels: Int?): String =
            listOfNotNull(title, lang, codec, channels?.takeIf { it > 0 }?.let { "${it}ch" })
                .filter { it.isNotBlank() }.joinToString(" · ").ifEmpty { "Track" }
    }
}
