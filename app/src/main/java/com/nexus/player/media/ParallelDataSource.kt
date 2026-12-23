package com.nexus.player.media

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nexus.player.diag.DiagLog
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Fills the buffer over several connections for sources that throttle each one. The first chunk streams from the
 * normal request (start and seek latency unchanged) while the next [ahead] chunks download as separate ranges.
 * Small, unknown-length or non-range responses (HLS segments, live) stay on one connection, and any failed chunk
 * drops back to one connection at the current byte. Extra memory is at most (ahead + 1) × chunk.
 */
@UnstableApi
class ParallelDataSource(
    private val upstream: DataSource.Factory,
    private val chunkBytes: Int = CHUNK_BYTES,
    private val minBytes: Long = MIN_BYTES,
    private val ahead: Int = AHEAD,
    /** Ask the redirect target for later chunks. Only safe when there are no custom headers to carry to another host. */
    private val reuseRedirect: Boolean = false,
) : BaseDataSource(true) {

    class Factory(private val upstream: DataSource.Factory, private val reuseRedirect: Boolean) : DataSource.Factory {
        override fun createDataSource(): DataSource = ParallelDataSource(upstream, reuseRedirect = reuseRedirect)
    }

    /** One per open(), so workers left over from a seek see their own flag and never the next request's. */
    private class Session { @Volatile var closed = false }

    private var session = Session()
    private var spec: DataSpec? = null
    private var single: DataSource? = null
    private var parallel = false
    private var chunk: ByteArray? = null
    private var chunkPos = 0
    private val pending = ArrayDeque<Future<ByteArray>>()
    private var nextStart = 0L
    /** While parallel, the first request only supplies bytes before this. */
    private var firstEnd = 0L
    private var position = 0L
    private var end = 0L
    private var uri: Uri? = null
    private var headers: Map<String, List<String>> = emptyMap()

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        session = Session()
        spec = dataSpec
        val first = upstream.createDataSource()
        single = first
        val length = first.open(dataSpec)
        uri = first.uri
        headers = first.responseHeaders
        position = dataSpec.position
        end = if (length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else position + length
        parallel = length != C.LENGTH_UNSET.toLong() && length >= minBytes &&
            dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET && acceptsRanges(headers)
        if (parallel) {
            DiagLog.log("parallel") { "on at byte $position, $length left" }
            nextStart = minOf(end, position + chunkBytes)
            firstEnd = nextStart
            chunkPos = 0
            fill()
        }
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        val max = minOf(length.toLong(), end - position).toInt()
        val n: Int
        val source = single
        if (source != null) {
            val limit = if (parallel) minOf(max.toLong(), firstEnd - position).toInt() else max
            n = source.read(buffer, offset, limit)
            if (n == C.RESULT_END_OF_INPUT) {
                if (!parallel) return n
                fallBack() // cut short: reopen at this byte
                return read(buffer, offset, length)
            }
        } else {
            val data = chunk ?: takeChunk() ?: return read(buffer, offset, length)
            n = minOf(max, data.size - chunkPos)
            System.arraycopy(data, chunkPos, buffer, offset, n)
            chunkPos += n
            if (chunkPos == data.size) { chunk = null; chunkPos = 0 }
        }
        position += n
        if (parallel && single != null && position >= firstEnd) closeSingle()
        bytesTransferred(n)
        return n
    }

    private fun fill() {
        while (pending.size < ahead && nextStart < end) {
            val start = nextStart
            val size = minOf(chunkBytes.toLong(), end - start).toInt()
            val s = session
            // Resolving the redirect again for every chunk can cost more than the chunk itself.
            val resolved = uri.takeIf { reuseRedirect }
            val request = if (resolved == null) spec!! else spec!!.buildUpon().setUri(resolved).build()
            pending.addLast(pool.submit(Callable { fetch(s, request, start, size) }))
            nextStart += size
        }
    }

    /** Next downloaded chunk, or null after falling back to one connection. */
    private fun takeChunk(): ByteArray? {
        val next = pending.removeFirstOrNull() ?: run { fallBack(); return null }
        val data = try {
            next.get()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        } catch (e: ExecutionException) {
            DiagLog.log("parallel") { "chunk failed, back to one connection: ${e.cause?.javaClass?.simpleName}" }
            fallBack()
            return null
        }
        chunk = data
        fill()
        return data
    }

    private fun fetch(s: Session, request: DataSpec, start: Long, size: Int): ByteArray {
        val source = upstream.createDataSource()
        try {
            if (s.closed) throw IOException("closed")
            source.open(request.buildUpon().setPosition(start).setLength(size.toLong()).build())
            val out = ByteArray(size)
            var done = 0
            while (done < size) {
                if (s.closed) throw IOException("closed")
                val n = source.read(out, done, minOf(READ_BYTES, size - done))
                if (n == C.RESULT_END_OF_INPUT) throw IOException("short chunk")
                done += n
            }
            return out
        } finally {
            runCatching { source.close() }
        }
    }

    private fun fallBack() {
        stopWorkers()
        closeSingle()
        parallel = false
        session = Session()
        val source = upstream.createDataSource()
        single = source
        source.open(spec!!.buildUpon().setPosition(position).setLength(if (end == Long.MAX_VALUE) C.LENGTH_UNSET.toLong() else end - position).build())
    }

    private fun stopWorkers() {
        session.closed = true
        pending.forEach { it.cancel(true) }
        pending.clear()
        chunk = null
        chunkPos = 0
    }

    private fun closeSingle() {
        val source = single ?: return
        single = null
        source.close()
    }

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = headers

    override fun close() {
        stopWorkers()
        parallel = false
        try {
            closeSingle()
        } finally {
            if (uri != null) { uri = null; transferEnded() }
        }
    }

    companion object {
        const val CHUNK_BYTES = 4 * 1024 * 1024
        const val MIN_BYTES = 32L * 1024 * 1024
        const val AHEAD = 3
        private const val READ_BYTES = 64 * 1024
        private val pool = Executors.newCachedThreadPool { r -> Thread(r, "parallel-dl").apply { isDaemon = true } }

        fun acceptsRanges(headers: Map<String, List<String>>): Boolean = headers.entries.any { (name, values) ->
            name.equals("Content-Range", true) || name.equals("Accept-Ranges", true) && values.any { it.equals("bytes", true) }
        }
    }
}
