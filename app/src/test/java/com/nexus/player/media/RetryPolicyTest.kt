package com.nexus.player.media

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {
    @Test fun retriesTransientNetworkErrorsUpToMax() {
        val c = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        assertTrue(RetryPolicy.shouldRetry(c, attempt = 0))
        assertTrue(RetryPolicy.shouldRetry(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, attempt = RetryPolicy.MAX_ATTEMPTS - 1))
        assertFalse(RetryPolicy.shouldRetry(c, attempt = RetryPolicy.MAX_ATTEMPTS))
    }

    @Test fun neverRetriesPermanentOrDecoderErrors() {
        assertFalse(RetryPolicy.shouldRetry(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 0))
        assertFalse(RetryPolicy.shouldRetry(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, 0))
        assertFalse(RetryPolicy.shouldRetry(PlaybackException.ERROR_CODE_DECODING_FAILED, 0))
    }

    @Test fun backoffGrowsAndIsCapped() {
        assertEquals(1_000L, RetryPolicy.delayMs(0))
        assertEquals(2_000L, RetryPolicy.delayMs(1))
        assertEquals(4_000L, RetryPolicy.delayMs(2))
        assertEquals(4_000L, RetryPolicy.delayMs(9))
    }
}
