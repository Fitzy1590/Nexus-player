package com.nexus.player.media

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvNetworkOptionsTest {
    @Test fun reconnectAndSubtitlePreroll() = assertEquals(
        listOf("stream-lavf-o" to "reconnect=1,reconnect_streamed=1", "demuxer-mkv-subtitle-preroll" to "yes"),
        MpvEngine.NETWORK_OPTIONS,
    )
}
