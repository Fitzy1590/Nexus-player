package com.nexus.player.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class ParallelDataSourceTest {
    private val data = ByteArray(10_000) { (it % 251).toByte() }
    private val opened = CopyOnWriteArrayList<Long>()

    private val asked = CopyOnWriteArrayList<String>()

    private fun source(ranges: Boolean = true, failAt: Long = -1, reuse: Boolean = false) = ParallelDataSource(
        DataSource.Factory {
            object : DataSource {
                private var at = 0
                private var stop = 0
                override fun addTransferListener(transferListener: TransferListener) {}
                override fun open(dataSpec: DataSpec): Long {
                    opened.add(dataSpec.position)
                    asked.add(dataSpec.uri.host!!)
                    // Fails only the bounded worker request, so the single-connection retry succeeds.
                    if (dataSpec.position == failAt && dataSpec.length != C.LENGTH_UNSET.toLong() && opened.count { it == failAt } == 1) throw IOException("boom")
                    at = dataSpec.position.toInt()
                    stop = if (dataSpec.length == C.LENGTH_UNSET.toLong()) data.size else at + dataSpec.length.toInt()
                    return (stop - at).toLong()
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (at >= stop) return C.RESULT_END_OF_INPUT
                    val n = minOf(length, stop - at, 333)
                    data.copyInto(buffer, offset, at, at + n)
                    at += n
                    return n
                }
                override fun getUri(): Uri = Uri.parse("http://cdn/video.mkv")
                override fun getResponseHeaders() = if (ranges) mapOf("Accept-Ranges" to listOf("bytes")) else emptyMap()
                override fun close() {}
            }
        },
        chunkBytes = 1_000, minBytes = 2_000, ahead = 3, reuseRedirect = reuse,
    )

    private fun readAll(source: ParallelDataSource, from: Long = 0): ByteArray {
        source.open(DataSpec.Builder().setUri("http://host/video.mkv").setPosition(from).build())
        val out = ByteArrayOutputStream()
        val buf = ByteArray(700)
        while (true) {
            val n = source.read(buf, 0, buf.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buf, 0, n)
        }
        source.close()
        return out.toByteArray()
    }

    @Test fun bytesArriveInOrderOverRanges() {
        assertArrayEquals(data, readAll(source()))
        assertEquals((0L until 10_000L step 1_000L).toList(), opened.sorted())
    }

    @Test fun laterChunksSkipTheRedirectWhenAllowed() {
        assertArrayEquals(data, readAll(source(reuse = true)))
        assertEquals(1, asked.count { it == "host" })
        assertEquals(9, asked.count { it == "cdn" })
    }

    @Test fun customHeadersKeepTheOriginalAddress() {
        readAll(source())
        assertEquals(10, asked.count { it == "host" })
    }

    @Test fun startsMidFile() = assertArrayEquals(data.copyOfRange(4_321, data.size), readAll(source(), from = 4_321))

    @Test fun serverWithoutRangesStaysOnOneConnection() {
        assertArrayEquals(data, readAll(source(ranges = false)))
        assertEquals(listOf(0L), opened.toList())
    }

    @Test fun failedChunkFallsBackWithoutLosingBytes() = assertArrayEquals(data, readAll(source(failAt = 3_000)))
}
