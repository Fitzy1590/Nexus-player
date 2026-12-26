package com.nexus.player.cast

import com.nexus.player.diag.DiagLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Phone-side sender (SPEC §24 C2). One session at a time. */
class CastProtocolEngine(private val client: HttpClient = HttpClient(CIO) { install(WebSockets) }) {
    private var session: DefaultClientWebSocketSession? = null
    private val _heartbeat = MutableStateFlow<Heartbeat?>(null)
    /** Latest TV position; null while disconnected. Drives the scrub bar and `mm:ss / mm:ss` label. */
    val heartbeat: StateFlow<Heartbeat?> = _heartbeat

    /** Connect with a saved [token] or a first-time [pin]. [onPaired] receives the token to store. Throws if refused. */
    suspend fun connect(scope: CoroutineScope, ip: String, port: Int, token: String?, pin: String?, onPaired: (String) -> Unit = {}) {
        close()
        val s = client.webSocketSession(host = ip, port = port, path = CastRules.PATH) {
            token?.let { header(CastRules.HEADER_TOKEN, it) }
            pin?.let { header(CastRules.HEADER_PIN, it) }
        }
        session = s
        scope.launch {
            try {
                for (f in s.incoming) {
                    if (f !is Frame.Text) continue
                    val t = f.readText()
                    CastCodec.decodePaired(t)?.let(onPaired) ?: CastCodec.decodeHeartbeat(t)?.let { _heartbeat.value = it }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { DiagLog.log("cast") { "link lost: ${e.javaClass.simpleName}" }
            } finally { _heartbeat.value = null }
        }
    }

    /** False when there is no live link; a TV that went away must not crash the phone app. */
    suspend fun send(c: CastCommand): Boolean =
        runCatching { session?.send(Frame.Text(CastCodec.encode(c))) != null }.getOrDefault(false)

    /** Frees the client's threads; the engine is unusable afterwards. */
    fun shutdown() = client.close()

    suspend fun close() { runCatching { session?.close() }; session = null; _heartbeat.value = null }
}
