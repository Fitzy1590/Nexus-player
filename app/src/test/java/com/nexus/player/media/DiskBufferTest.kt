package com.nexus.player.media

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

class DiskBufferTest {
    private val data = ByteArray(5_000_000) { (it % 251).toByte() }
    private val dir = File.createTempFile("disk", "").apply { delete() }
    private val opened = CopyOnWriteArrayList<Long>()
    private var failures = 0

    @After fun clean() { dir.deleteRecursively() }

    private fun stream(from: Long) = object : DiskBuffer.Stream {
        private var at = from.toInt()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (failures > 0) { failures--; throw IOException("boom") }
            if (at >= data.size) return -1
            val n = minOf(length, data.size - at, 33_333)
            data.copyInto(buffer, offset, at, at + n)
            at += n
            return n
        }
        override fun close() {}
    }

    private fun buffer(budget: Long = 10_000_000) =
        DiskBuffer(dir, data.size.toLong(), budget, chunkBytes = 100_000) { opened.add(it); stream(it) }

    private fun DiskBuffer.take(from: Int, count: Int): ByteArray {
        val out = ByteArray(count)
        var done = 0
        while (done < count) done += read((from + done).toLong(), out, done, count - done).also { check(it > 0) }
        return out
    }

    private fun waitFor(condition: () -> Boolean) {
        repeat(500) { if (condition()) return; Thread.sleep(10) }
        fail("timed out")
    }

    @Test fun readsTheWholeFileInOrder() {
        buffer().use {
            it.seek(0)
            assertArrayEquals(data, it.take(0, data.size))
            assertEquals(-1, it.read(data.size.toLong(), ByteArray(1), 0, 1))
        }
    }

    @Test fun aJumpIntoDownloadedBytesMakesNoRequest() {
        buffer().use {
            it.seek(0)
            waitFor { it.aheadBytes == data.size.toLong() }
            it.seek(3_000_000)
            assertArrayEquals(data.copyOfRange(3_000_000, 3_000_100), it.take(3_000_000, 100))
            assertEquals(listOf(0L), opened.toList())
        }
    }

    @Test fun aJumpPastTheDownloadStartsThere() {
        buffer(budget = 500_000).use {
            it.seek(0)
            it.take(0, 10)
            it.seek(4_000_123)
            assertArrayEquals(data.copyOfRange(4_000_123, 4_001_000), it.take(4_000_123, 877))
            assertTrue(4_000_123L in opened)
        }
    }

    @Test fun staysWithinItsBudgetAndKeepsOrderWhileEvicting() {
        buffer(budget = 500_000).use {
            it.seek(0)
            waitFor { it.aheadBytes >= 400_000 }
            Thread.sleep(50)
            assertTrue(it.aheadBytes <= 500_000)
            assertArrayEquals(data, it.take(0, data.size))
            assertTrue(dir.listFiles()!!.sumOf { f -> f.length() } <= 500_000)
        }
    }

    @Test fun rewindingToDroppedBytesDownloadsThemAgain() {
        buffer(budget = 500_000).use {
            it.seek(0)
            it.take(0, 2_000_000)
            it.seek(50)
            assertArrayEquals(data.copyOfRange(50, 250), it.take(50, 200))
        }
    }

    @Test fun aNetworkErrorReachesTheReaderAndTheNextSeekRetries() {
        failures = 1
        buffer().use {
            try { it.seek(0); it.take(0, 10); fail("expected the error") } catch (e: IOException) { assertEquals("boom", e.message) }
            it.seek(0)
            assertArrayEquals(data.copyOfRange(0, 10), it.take(0, 10))
            assertTrue(!it.broken)
        }
    }

    @Test fun closingDeletesTheFiles() {
        val b = buffer()
        b.seek(0)
        b.take(0, 10)
        b.close()
        assertTrue(!dir.exists())
    }
}
