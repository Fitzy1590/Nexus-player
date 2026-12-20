package com.nexus.player.cast

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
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
            } finally { _heartbeat.value = null }
        }
    }

    suspend fun send(c: CastCommand) { session?.send(Frame.Text(CastCodec.encode(c))) }

    suspend fun close() { session?.close(); session = null; _heartbeat.value = null }
}
