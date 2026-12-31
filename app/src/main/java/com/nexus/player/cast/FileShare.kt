package com.nexus.player.cast

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.head
import io.ktor.server.routing.routing
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.security.SecureRandom

/** One file the TV may fetch. [open] returns a stream already positioned at the given byte. */
class SharedFile(val name: String, val mime: String?, val length: Long, val open: (Long) -> InputStream)

/**
 * Phone-side HTTP server for casting files stored on the phone. It runs only while such a cast lasts and serves only
 * the given files, under a random path. The 32-character segment is also what [com.nexus.player.diag.Redactor] hides.
 */
class FileShare(private val files: List<SharedFile>) {
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private var server: EmbeddedServer<*, *>? = null

    /** Binds [host] on a free port and returns one URL per file, in order. */
    suspend fun start(host: String): List<String> {
        val s = embeddedServer(CIO, port = 0, host = host) {
            routing {
                head("/$token/{id}/{name}") { serve(call, body = false) }
                get("/$token/{id}/{name}") { serve(call, body = true) }
            }
        }
        server = s
        s.start(wait = false)
        val port = s.engine.resolvedConnectors().first().port
        val authority = if (':' in host) "[$host]:$port" else "$host:$port"
        return files.mapIndexed { i, f ->
            "http://$authority/$token/$i/${java.net.URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")}"
        }
    }

    fun stop() { server?.stop(300, 1_000); server = null }

    private suspend fun serve(call: ApplicationCall, body: Boolean) {
        val f = call.parameters["id"]?.toIntOrNull()?.let(files::getOrNull)
            ?: return call.respond(HttpStatusCode.NotFound)
        val asked = call.request.headers[HttpHeaders.Range]
        val range = ByteRange.parse(asked, f.length)
        call.response.header(HttpHeaders.AcceptRanges, "bytes")
        if (range == ByteRange.Unsatisfiable) {
            call.response.header(HttpHeaders.ContentRange, "bytes */${f.length}")
            return call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
        }
        val part = range as? ByteRange.Part
        if (part != null) call.response.header(HttpHeaders.ContentRange, "bytes ${part.first}-${part.last}/${f.length}")
        val from = part?.first ?: 0L
        val count = if (part != null) part.last - part.first + 1 else f.length
        val code = if (part != null) HttpStatusCode.PartialContent else HttpStatusCode.OK
        val type = f.mime?.let { runCatching { ContentType.parse(it) }.getOrNull() } ?: ContentType.Application.OctetStream
        call.respond(if (body) Body(f, from, count, code, type) else Head(count, code, type))
    }

    private class Head(
        override val contentLength: Long,
        override val status: HttpStatusCode,
        override val contentType: ContentType,
    ) : OutgoingContent.NoContent()

    private class Body(
        private val file: SharedFile,
        private val from: Long,
        override val contentLength: Long,
        override val status: HttpStatusCode,
        override val contentType: ContentType,
    ) : OutgoingContent.WriteChannelContent() {
        override suspend fun writeTo(channel: ByteWriteChannel) = withContext(Dispatchers.IO) {
            file.open(from).use { input ->
                val buf = ByteArray(64 * 1024)
                var left = contentLength
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n < 0) break
                    channel.writeFully(buf, 0, n)
                    left -= n
                }
            }
        }
    }
}

/** A single `Range: bytes=…` request. */
sealed interface ByteRange {
    data class Part(val first: Long, val last: Long) : ByteRange
    data object Whole : ByteRange
    data object Unsatisfiable : ByteRange

    companion object {
        /** Missing, malformed or multi-range headers mean the whole file, as HTTP allows. */
        fun parse(header: String?, length: Long): ByteRange {
            val m = header?.let { Regex("""\s*bytes=(\d*)-(\d*)\s*""").matchEntire(it) } ?: return Whole
            val (a, b) = m.destructured
            if (a.isEmpty()) { // suffix: the last n bytes
                val n = b.toLongOrNull() ?: return Whole
                return if (n == 0L || length == 0L) Unsatisfiable else Part((length - n).coerceAtLeast(0), length - 1)
            }
            val first = a.toLongOrNull() ?: return Whole
            val last = if (b.isEmpty()) length - 1 else b.toLongOrNull() ?: return Whole
            if (first >= length) return Unsatisfiable
            return if (last < first) Whole else Part(first, minOf(last, length - 1))
        }
    }
}
