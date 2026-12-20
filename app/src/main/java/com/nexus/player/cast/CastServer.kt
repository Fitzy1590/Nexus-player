package com.nexus.player.cast

import com.nexus.player.diag.DiagLog
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** TV-side Ktor WebSocket endpoint. No command is accepted before [Pairing] succeeds. */
class CastServer(
    private val port: Int,
    private val pairing: Pairing,
    private val onCommand: (CastCommand) -> Unit,
    private val heartbeat: () -> Heartbeat?,
) {
    private var server: EmbeddedServer<*, *>? = null

    fun start() {
        if (server != null) return
        server = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(WebSockets) { maxFrameSize = CastRules.MAX_FRAME_BYTES }
            routing {
                webSocket(CastRules.PATH) {
                    val h = call.request.headers
                    val auth = pairing.authorize(h[CastRules.HEADER_TOKEN], h[CastRules.HEADER_PIN])
                    if (auth !is Pairing.Result.Ok) {
                        DiagLog.log("cast") { "rejected connection" }
                        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "auth"))
                        return@webSocket
                    }
                    if (auth.fresh) send(Frame.Text(CastCodec.encodePaired(auth.token)))
                    val beat = launch {
                        while (isActive) {
                            heartbeat()?.let { send(Frame.Text(CastCodec.encode(it))) }
                            delay(CastRules.HEARTBEAT_MS)
                        }
                    }
                    try {
                        for (frame in incoming) {
                            if (frame !is Frame.Text) continue
                            val cmd = CastCodec.decode(frame.readText())
                            if (cmd == null) DiagLog.log("cast") { "ignored message" } else {
                                DiagLog.log("cast") { "cmd=$cmd" }
                                onCommand(cmd)
                            }
                        }
                    } finally { beat.cancel() }
                }
            }
        }.also { it.start(wait = false) }
    }

    fun stop() { server?.stop(300, 1_000); server = null }
}
