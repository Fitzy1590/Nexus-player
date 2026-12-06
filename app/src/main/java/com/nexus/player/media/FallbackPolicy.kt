package com.nexus.player.media

/** Audio-track playability check (Media3 is the only engine; libmpv was removed in 0.4.12). */
object FallbackPolicy {
    /** Exo raises no error when no audio track is renderable (e.g. E-AC3/Atmos with passthrough blocked and no PCM decoder): video plays silent. */
    fun audioUnplayable(audioGroups: Int, anySelected: Boolean, audioDisabled: Boolean): Boolean =
        audioGroups > 0 && !anySelected && !audioDisabled
}
