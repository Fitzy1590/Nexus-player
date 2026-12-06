package com.nexus.player.media

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackPolicyTest {
    @Test fun decoderFailuresFallBack() {
        assertTrue(FallbackPolicy.shouldFallBack(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertTrue(FallbackPolicy.shouldFallBack(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertTrue(FallbackPolicy.shouldFallBack(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
    }

    @Test fun silentAudioFallsBack() {
        assertTrue(FallbackPolicy.audioUnplayable(audioGroups = 2, anySelected = false, audioDisabled = false))
        assertFalse(FallbackPolicy.audioUnplayable(audioGroups = 2, anySelected = true, audioDisabled = false))
        assertFalse(FallbackPolicy.audioUnplayable(audioGroups = 0, anySelected = false, audioDisabled = false))
        assertFalse(FallbackPolicy.audioUnplayable(audioGroups = 2, anySelected = false, audioDisabled = true))
    }

    @Test fun networkErrorsStayOnExo() {
        assertFalse(FallbackPolicy.shouldFallBack(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(FallbackPolicy.shouldFallBack(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
    }
}
