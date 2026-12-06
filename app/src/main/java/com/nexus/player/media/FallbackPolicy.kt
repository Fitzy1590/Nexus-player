package com.nexus.player.media

import androidx.media3.common.PlaybackException

/** libmpv takes over only for decoder/format failures (player-core.md); network and I/O errors stay on Exo. */
object FallbackPolicy {
    private val DECODER_CODES = setOf(
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    )

    fun shouldFallBack(errorCode: Int): Boolean = errorCode in DECODER_CODES

    /** Exo raises no error when no audio track is renderable (e.g. E-AC3/Atmos with passthrough blocked and no PCM decoder): video plays silent. */
    fun audioUnplayable(audioGroups: Int, anySelected: Boolean, audioDisabled: Boolean): Boolean =
        audioGroups > 0 && !anySelected && !audioDisabled
}
