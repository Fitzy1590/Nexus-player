package com.nexus.player.media

import org.junit.Assert.assertEquals
import org.junit.Test

class MpvTrackTest {
    @Test fun labelJoinsAvailableParts() =
        assertEquals("Commentary · eng · truehd · 8ch", MpvTrack.label("Commentary", "eng", "truehd", 8))

    @Test fun labelSkipsMissingAndBlank() = assertEquals("eng · ac3", MpvTrack.label(null, "eng", "ac3", 0))
    @Test fun labelFallsBack() = assertEquals("Track", MpvTrack.label(" ", null, null, null))
}
