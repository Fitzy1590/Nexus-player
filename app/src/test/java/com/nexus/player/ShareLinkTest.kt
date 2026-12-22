package com.nexus.player

import com.nexus.player.share.ShareLink
import com.nexus.player.share.ShareTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLinkTest {
    private fun youtube(id: String, start: Int = 0) = ShareTarget.YouTube(id, start)

    @Test fun youtubeLinkShapes() {
        val id = "dQw4w9WgXcQ"
        assertEquals(youtube(id), ShareLink.parse("https://youtu.be/$id?si=abc"))
        assertEquals(youtube(id), ShareLink.parse("https://www.youtube.com/watch?feature=share&v=$id"))
        assertEquals(youtube(id), ShareLink.parse("Look: https://youtube.com/shorts/$id."))
        assertEquals(youtube(id), ShareLink.parse("https://m.youtube.com/live/$id"))
        assertEquals(youtube(id, 90), ShareLink.parse("https://youtu.be/$id?t=1m30s"))
        assertEquals(youtube(id, 42), ShareLink.parse("https://youtu.be/$id?t=42"))
    }

    @Test fun facebookLinks() {
        val reel = "https://www.facebook.com/reel/123456"
        assertEquals(ShareTarget.Facebook(reel), ShareLink.parse(reel))
        assertFalse(ShareLink.isFacebookShortLink(reel))
        assertTrue(ShareLink.isFacebookShortLink("https://www.facebook.com/share/r/AbC123/"))
        assertTrue(ShareLink.isFacebookShortLink("https://fb.watch/xyz/"))
    }

    @Test fun otherLinksPlayNativelyAndLookalikeHostsAreNotEmbedded() {
        for (url in listOf("https://cdn.example.com/a.mp4?sig=1", "https://notyoutube.com/watch?v=dQw4w9WgXcQ", "https://facebook.com.evil.test/reel/1"))
            assertEquals(ShareTarget.Direct(url), ShareLink.parse(url))
    }

    @Test fun facebookRedirectsBecomePluginAddresses() {
        val reel = "https://www.facebook.com/reel/1064357103048488/"
        assertEquals(reel, ShareLink.canonicalFacebook("$reel?rdid=x&share_url=https%3A%2F%2Ffacebook.com"))
        assertEquals("https://www.facebook.com/watch/?v=42", ShareLink.canonicalFacebook("https://www.facebook.com/watch/?v=42&mibextid=z"))
        assertEquals(reel, ShareLink.canonicalFacebook("https://www.facebook.com/login/?next=https%3A%2F%2Fwww.facebook.com%2Freel%2F1064357103048488%2F"))
        assertNull(ShareLink.canonicalFacebook("https://www.facebook.com/login/"))
        assertNull(ShareLink.canonicalFacebook("https://evil.test/reel/1"))
    }

    @Test fun videoFitsTheScreenInBothOrientations() {
        assertEquals(1080 to 1920, ShareLink.fit(1080, 2200, 9f / 16f))
        assertEquals(562 to 1000, ShareLink.fit(2200, 1000, 0.5625f))
        assertEquals(2200 to 1000, ShareLink.fit(2200, 1000, 0f))
    }

    @Test fun speedButtonCycles() {
        assertEquals(1.25f, ShareLink.nextSpeed(1f), 0f)
        assertEquals(1f, ShareLink.nextSpeed(2f), 0f)
    }

    @Test fun nothingPlayable() {
        assertNull(ShareLink.parse(null))
        assertNull(ShareLink.parse("no link here"))
        assertNull(ShareLink.parse("intent://x#Intent;end"))
    }

    @Test fun embedCannotBeBrokenOutOfByTheSharedUrl() {
        val url = ShareLink.facebookEmbedUrl("https://facebook.com/x'\"><script>")
        assertFalse("<script>" in url || "'" in url)
    }
}
