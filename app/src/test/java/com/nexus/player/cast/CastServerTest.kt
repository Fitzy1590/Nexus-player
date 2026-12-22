package com.nexus.player.cast

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real sockets on loopback: the protocol end to end, TV server ↔ Ktor client. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CastServerTest {
    private class Mem : PairStore { override var token: String? = null }
    private val got = LinkedBlockingQueue<CastCommand>()
    private val pairing = Pairing(Mem())
    private val port = ServerSocket(0).use { it.localPort }
    private val server = CastServer(port, pairing, { got.add(it) }) { Heartbeat(165_000, 2_710_000, true) }
    private val client = HttpClient(CIO) { install(WebSockets) }

    @Before fun up() = server.start()
    @After fun down() { client.close(); server.stop() }

    private suspend fun connect(token: String? = null, pin: String? = null) =
        client.webSocketSession(host = "127.0.0.1", port = port, path = CastRules.PATH) {
            token?.let { header(CastRules.HEADER_TOKEN, it) }
            pin?.let { header(CastRules.HEADER_PIN, it) }
        }

    @Test fun unauthenticatedSocketIsClosedAndCommandsNeverDelivered() = runBlocking {
        withTimeout(10_000) {
            val s = connect()
            runCatching { s.send(Frame.Text(CastCodec.encode(CastCommand.Seek(1)))) }
            s.incoming.receiveCatching() // closed by server
        }
        assertEquals(null, got.poll(500, TimeUnit.MILLISECONDS))
    }

    @Test fun pinPairsThenDeliversCommandsAndHeartbeats() = runBlocking {
        withTimeout(15_000) {
            val s = connect(pin = pairing.pin)
            val token = CastCodec.decodePaired((s.incoming.receive() as Frame.Text).readText())
            assertTrue(!token.isNullOrEmpty())
            s.send(Frame.Text(CastCodec.encode(CastCommand.Seek(42_000))))
            assertEquals(CastCommand.Seek(42_000), got.poll(5, TimeUnit.SECONDS))
            val hb = CastCodec.decodeHeartbeat((s.incoming.receive() as Frame.Text).readText())
            assertEquals(Heartbeat(165_000, 2_710_000, true), hb)
            s.close()
            // reconnect with the token alone
            val s2 = connect(token = token)
            s2.send(Frame.Text(CastCodec.encode(CastCommand.Pause)))
            assertEquals(CastCommand.Pause, got.poll(5, TimeUnit.SECONDS))
            s2.close()
        }
    }

    @Test fun sendingWithoutALiveLinkReturnsFalseInsteadOfThrowing() = runBlocking {
        withTimeout(15_000) {
            val engine = CastProtocolEngine(client)
            assertEquals(false, engine.send(CastCommand.Pause))
            engine.connect(this, "127.0.0.1", port, null, pairing.pin)
            engine.close()
            assertEquals(false, engine.send(CastCommand.Seek(1)))
        }
    }
}
