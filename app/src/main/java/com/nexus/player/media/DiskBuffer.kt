package com.nexus.player.media

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/**
 * Read-ahead of one remote file on storage. A worker downloads from the reader's position into chunk files, keeps
 * going while the player is full or paused, and stops [budget] bytes ahead. Chunks stay until the space is needed
 * (those behind the reader go first), so a jump into downloaded bytes needs no request.
 */
class DiskBuffer(
    private val dir: File,
    private val length: Long,
    private val budget: Long,
    private val chunkBytes: Int = CHUNK_BYTES,
    /** A new download starting at the given byte. */
    private val connect: (Long) -> Stream,
) : Closeable {
    interface Stream : Closeable {
        /** Like [java.io.InputStream.read]: -1 at the end. */
        fun read(buffer: ByteArray, offset: Int, length: Int): Int
    }

    /** Downloaded bytes [from, to) of one chunk. */
    private class Chunk(val file: File, var from: Int, var to: Int)

    private val lock = Object()
    private val chunks = HashMap<Long, Chunk>()
    private var reader = 0L
    /** Bumped to abandon the current worker; a stale one never touches the chunks again. */
    private var generation = 0
    private var downloadAt = -1L
    private var failure: IOException? = null
    private var closed = false
    private var open: Pair<Chunk, RandomAccessFile>? = null

    /** Storage itself failed (full, removed); the caller should read from the network instead. */
    @Volatile var broken = false; private set

    init { dir.mkdirs() }

    /** Contiguous downloaded bytes ahead of the reader. */
    val aheadBytes: Long get() = synchronized(lock) { frontier() - reader }

    /** Moves the reader. [ready] is a connection already open at [position], used instead of dialling again. */
    fun seek(position: Long, ready: Stream? = null): Unit = synchronized(lock) {
        reader = position
        failure = null
        // Keep the running download if the bytes are here, or it is about to reach them.
        val coming = downloadAt >= 0 && (frontier() > position || position - downloadAt in 0..NEAR_BYTES)
        if (coming && ready == null) lock.notifyAll() else start(ready)
    }

    /** Blocks until bytes at [position] are downloaded. -1 at the end of the file. */
    fun read(position: Long, buffer: ByteArray, offset: Int, max: Int): Int = synchronized(lock) {
        if (position >= length) return -1
        if (position != reader) { reader = position; lock.notifyAll() }
        while (true) {
            if (closed) throw IOException("closed")
            val index = position / chunkBytes
            val at = (position % chunkBytes).toInt()
            val c = chunks[index]
            if (c != null && at >= c.from && at < c.to) {
                val n = minOf(max, c.to - at)
                disk {
                    val file = open?.takeIf { it.first === c }?.second
                        ?: RandomAccessFile(c.file, "r").also { open?.second?.close(); open = c to it }
                    file.seek(at.toLong())
                    file.readFully(buffer, offset, n)
                }
                reader = position + n
                lock.notifyAll()
                return n
            }
            failure?.let { throw it }
            if (downloadAt < 0 || position - downloadAt !in 0..NEAR_BYTES) start(null)
            try { lock.wait(WAIT_MS) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
        @Suppress("UNREACHABLE_CODE") -1
    }

    override fun close(): Unit = synchronized(lock) {
        if (closed) return
        closed = true
        generation++
        runCatching { open?.second?.close() }
        open = null
        chunks.clear()
        dir.deleteRecursively()
        lock.notifyAll()
    }

    /** First byte at or after the reader that is not downloaded. */
    private fun frontier(): Long {
        var at = reader
        while (at < length) {
            val c = chunks[at / chunkBytes] ?: break
            val off = (at % chunkBytes).toInt()
            if (off < c.from || off >= c.to) break
            at = at / chunkBytes * chunkBytes + c.to
        }
        return at
    }

    private fun start(ready: Stream?) {
        val mine = ++generation
        downloadAt = frontier()
        // [ready] begins at the reader; if those bytes are already here it is of no use.
        val usable = if (ready != null && downloadAt != reader) { runCatching { ready.close() }; null } else ready
        Thread({ download(mine, usable) }, "disk-buffer").apply { isDaemon = true }.start()
        lock.notifyAll()
    }

    private fun download(mine: Int, ready: Stream?) {
        var stream = ready
        var streamAt = downloadAt
        val data = ByteArray(READ_BYTES)
        try {
            while (true) {
                val want: Long
                synchronized(lock) {
                    while (mine == generation && frontier().let { it >= length || it - reader >= budget - chunkBytes }) lock.wait(WAIT_MS)
                    if (mine != generation) return
                    want = frontier()
                    downloadAt = want
                }
                if (stream == null || streamAt != want) {
                    stream?.close()
                    stream = connect(want)
                    streamAt = want
                }
                val off = (want % chunkBytes).toInt()
                val n = stream.read(data, 0, minOf(data.size.toLong(), (chunkBytes - off).toLong(), length - want).toInt())
                if (n < 0) throw IOException("download ended early at $want")
                synchronized(lock) {
                    if (mine != generation) return
                    disk { store(want / chunkBytes, off, data, n) }
                    streamAt = want + n
                    downloadAt = streamAt
                    lock.notifyAll()
                }
            }
        } catch (e: Exception) {
            synchronized(lock) {
                if (mine != generation) return
                failure = e as? IOException ?: IOException(e)
                downloadAt = -1
                lock.notifyAll()
            }
        } finally {
            runCatching { stream?.close() }
        }
    }

    private fun store(index: Long, off: Int, data: ByteArray, n: Int) {
        val c = chunks[index] ?: run {
            evict()
            Chunk(File(dir, index.toString()), off, off).also { chunks[index] = it }
        }
        if (off != c.to) { c.from = off; c.to = off }
        RandomAccessFile(c.file, "rw").use { it.seek(off.toLong()); it.write(data, 0, n) }
        c.to = off + n
    }

    private fun evict() {
        val current = reader / chunkBytes
        while ((chunks.size + 1L) * chunkBytes > budget) {
            val victim = chunks.keys.filter { it < current }.minOrNull() ?: chunks.keys.filter { it > current }.maxOrNull() ?: return
            chunks.remove(victim)?.file?.delete()
        }
    }

    private inline fun disk(block: () -> Unit) {
        try { block() } catch (e: IOException) { broken = true; throw e }
    }

    companion object {
        const val CHUNK_BYTES = 4 * 1024 * 1024
        private const val READ_BYTES = 64 * 1024
        /** A target this close past the download is waited for rather than requested again. */
        private const val NEAR_BYTES = 1L * 1024 * 1024
        private const val WAIT_MS = 500L
    }
}
