package com.nexus.player.media

import androidx.media3.common.PlaybackException

/** Transient network failures are retried with backoff (position kept by the player); everything else surfaces at once. */
object RetryPolicy {
    const val MAX_ATTEMPTS = 3
    private val TRANSIENT = setOf(
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    )

    fun shouldRetry(errorCode: Int, attempt: Int): Boolean = errorCode in TRANSIENT && attempt < MAX_ATTEMPTS

    /** 1 s, 2 s, 4 s, then capped at 4 s. */
    fun delayMs(attempt: Int): Long = 1_000L shl attempt.coerceIn(0, 2)
}
