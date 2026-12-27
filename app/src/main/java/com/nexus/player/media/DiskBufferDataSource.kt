package com.nexus.player.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nexus.player.diag.DiagLog
import java.io.File
import java.io.IOException

/**
 * Serves a large, seekable HTTP file through a [DiskBuffer]. Everything else (HLS segments, live, small files)
 * passes straight to [upstream], and so does the rest of the file if storage fails.
 */
@UnstableApi
class DiskBufferDataSource(private val upstream: DataSource.Factory, private val store: Store) : BaseDataSource(true) {

    class Factory(private val upstream: DataSource.Factory, private val store: Store) : DataSource.Factory {
        override fun createDataSource(): DataSource = DiskBufferDataSource(upstream, store)
    }

    /** The one buffered file of a playback; it outlives the data sources the player opens and closes on each seek. */
    class Store(private val dir: File, private val budget: Long, private val chunkBytes: Int = DiskBuffer.CHUNK_BYTES, val minBytes: Long = ParallelDataSource.MIN_BYTES) {
        class Entry(val key: Uri, val length: Long, val uri: Uri?, val headers: Map<String, List<String>>, val buffer: DiskBuffer)

        @Volatile var entry: Entry? = null; private set
        private var released = false

        val aheadBytes: Long get() = entry?.buffer?.aheadBytes ?: 0L

        @Synchronized
        fun create(key: Uri, length: Long, uri: Uri?, headers: Map<String, List<String>>, connect: (Long) -> DiskBuffer.Stream): Entry? {
            if (released || entry != null) return null
            return Entry(key, length, uri, headers, DiskBuffer(dir, length, budget, chunkBytes, connect)).also { entry = it }
        }

        @Synchronized
        fun release() {
            released = true
            entry?.buffer?.close()
            entry = null
        }

        companion object {
            private const val SPARE_BYTES = 1_000_000_000L

            /** Null when off or storage is nearly full. Clears what an earlier playback left behind. */
            fun open(cacheDir: File, gb: Int): Store? {
                val root = File(cacheDir, "diskbuffer")
                root.deleteRecursively()
                if (gb <= 0) return null
                val budget = minOf(gb * 1_000_000_000L, cacheDir.usableSpace - SPARE_BYTES)
                if (budget < 256_000_000L) return null
                return Store(File(root, System.nanoTime().toString()), budget)
            }
        }
    }

    private var entry: Store.Entry? = null
    private var single: DataSource? = null
    private var spec: DataSpec? = null
    private var position = 0L
    private var end = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        spec = dataSpec
        position = dataSpec.position
        var found = store.entry?.takeIf { it.key == dataSpec.uri && !it.buffer.broken && dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET }
        val length: Long
        if (found != null) {
            if (position > found.length) throw IOException("position past the end")
            length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) found.length - position else minOf(dataSpec.length, found.length - position)
            found.buffer.seek(position)
        } else {
            val first = upstream.createDataSource()
            single = first
            length = first.open(dataSpec)
            found = adopt(dataSpec, first, length)
        }
        entry = found
        end = if (length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else position + length
        opened = true
        transferStarted(dataSpec)
        return length
    }

    /** Hands the open connection to a new buffer when the file is worth buffering. */
    private fun adopt(dataSpec: DataSpec, first: DataSource, length: Long): Store.Entry? {
        // Only an open-ended request reveals the full length.
        if (dataSpec.length != C.LENGTH_UNSET.toLong() || length == C.LENGTH_UNSET.toLong() || length < store.minBytes) return null
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET || !ParallelDataSource.acceptsRanges(first.responseHeaders)) return null
        val network = upstream
        val created = store.create(dataSpec.uri, position + length, first.uri, first.responseHeaders) { at ->
            val source = network.createDataSource()
            try {
                source.open(dataSpec.buildUpon().setPosition(at).setLength(C.LENGTH_UNSET.toLong()).build())
            } catch (e: IOException) {
                runCatching { source.close() }
                throw e
            }
            stream(source)
        } ?: return null
        single = null
        created.buffer.seek(position, stream(first))
        DiagLog.log("disk") { "buffering from byte $position, $length left" }
        return created
    }

    private fun stream(source: DataSource) = object : DiskBuffer.Stream {
        override fun read(buffer: ByteArray, offset: Int, length: Int) = source.read(buffer, offset, length)
        override fun close() = source.close()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        val max = minOf(length.toLong(), end - position).toInt()
        val disk = entry
        val n = if (disk != null) {
            try {
                disk.buffer.read(position, buffer, offset, max)
            } catch (e: IOException) {
                if (!disk.buffer.broken) throw e
                DiagLog.log("disk") { "storage failed, back to the network: ${e.javaClass.simpleName}" }
                entry = null
                val source = upstream.createDataSource()
                single = source
                source.open(spec!!.buildUpon().setPosition(position).setLength(if (end == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else end - position).build())
                return read(buffer, offset, length)
            }
        } else {
            single!!.read(buffer, offset, max)
        }
        if (n == C.RESULT_END_OF_INPUT) return n
        position += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = entry?.uri ?: single?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = entry?.headers ?: single?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            single?.close()
        } finally {
            single = null
            entry = null
            if (opened) { opened = false; transferEnded() }
        }
    }
}
