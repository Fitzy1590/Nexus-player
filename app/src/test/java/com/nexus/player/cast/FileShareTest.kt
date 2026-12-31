package com.nexus.player.cast

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class FileShareTest {
    private val data = ByteArray(200_000) { (it % 251).toByte() }
    private val file = SharedFile("My film.mp4", "video/mp4", data.size.toLong()) { from ->
        ByteArrayInputStream(data).also { it.skip(from) }
    }

    @Test fun rangeHeaders() {
        assertEquals(ByteRange.Whole, ByteRange.parse(null, 100))
        assertEquals(ByteRange.Whole, ByteRange.parse("bytes=0-1,5-6", 100))
        assertEquals(ByteRange.Part(10, 99), ByteRange.parse("bytes=10-", 100))
        assertEquals(ByteRange.Part(10, 19), ByteRange.parse("bytes=10-19", 100))
        assertEquals(ByteRange.Part(90, 99), ByteRange.parse("bytes=-10", 100))
        assertEquals(ByteRange.Unsatisfiable, ByteRange.parse("bytes=100-", 100))
    }

    @Test fun servesWholeAndPartialFiles() = runBlocking {
        val share = FileShare(listOf(file))
        try {
            val url = share.start("127.0.0.1").single()
            assertTrue(url.endsWith("/0/My%20film.mp4"))

            val whole = URL(url).openConnection() as HttpURLConnection
            assertEquals(200, whole.responseCode)
            assertArrayEquals(data, whole.inputStream.use { it.readBytes() })

            val part = URL(url).openConnection() as HttpURLConnection
            part.setRequestProperty("Range", "bytes=150000-")
            assertEquals(206, part.responseCode)
            assertEquals("bytes 150000-199999/200000", part.getHeaderField("Content-Range"))
            assertArrayEquals(data.copyOfRange(150_000, 200_000), part.inputStream.use { it.readBytes() })

            val guess = URL(url.replace(Regex("/[0-9a-f]{32}/"), "/nope/")).openConnection() as HttpURLConnection
            assertEquals(404, guess.responseCode)
        } finally { share.stop() }
    }

    @Test fun shareUrlIsRedactedInLogs() = runBlocking {
        val share = FileShare(listOf(file))
        try {
            val url = share.start("127.0.0.1").single()
            val token = url.split('/')[3]
            assertTrue(token !in com.nexus.player.diag.Redactor.redact("uri=$url"))
        } finally { share.stop() }
    }
}
