package com.nexus.player.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class DiskBufferDataSourceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val data = ByteArray(10_000) { (it % 251).toByte() }
    private val opened = CopyOnWriteArrayList<Long>()

    private val upstream = DataSource.Factory {
        object : DataSource {
            private var at = 0
            override fun addTransferListener(transferListener: TransferListener) {}
            override fun open(dataSpec: DataSpec): Long {
                opened.add(dataSpec.position)
                at = dataSpec.position.toInt()
                return (data.size - at).toLong()
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (at >= data.size) return C.RESULT_END_OF_INPUT
                val n = minOf(length, data.size - at, 333)
                data.copyInto(buffer, offset, at, at + n)
                at += n
                return n
            }
            override fun getUri(): Uri = Uri.parse("http://host/video.mkv")
            override fun getResponseHeaders() = mapOf("Accept-Ranges" to listOf("bytes"))
            override fun close() {}
        }
    }

    private fun read(store: DiskBufferDataSource.Store, from: Long, count: Int): ByteArray {
        val source = DiskBufferDataSource(upstream, store)
        source.open(DataSpec.Builder().setUri("http://host/video.mkv").setPosition(from).build())
        val out = ByteArray(count)
        var done = 0
        while (done < count) done += source.read(out, done, count - done).also { check(it > 0) }
        source.close()
        return out
    }

    @Test fun reopeningInsideTheBufferMakesNoRequest() {
        val store = DiskBufferDataSource.Store(tmp.newFolder(), 1_000_000, chunkBytes = 1_000, minBytes = 2_000)
        assertArrayEquals(data, read(store, 0, data.size))
        assertArrayEquals(data.copyOfRange(6_000, 6_500), read(store, 6_000, 500))
        assertEquals(listOf(0L), opened.toList())
        store.release()
    }
}
