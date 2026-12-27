package com.nexus.player.cast

import android.content.Context
import com.nexus.player.data.CastDeviceEntity
import com.nexus.player.data.NexusDb
import com.nexus.player.diag.DiagLog
import com.nexus.player.intent.StreamRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Phone-side owner of discovery, saved devices and the TV connection (SPEC §24). */
class CastSession(ctx: Context, private val scope: CoroutineScope) {
    private val dao = NexusDb.get(ctx).castDevices()
    private val discovery = DeviceDiscoveryManager(ctx)
    private val engine = CastProtocolEngine()
    private var scan: Job? = null

    /** Remembered devices, favourites first. */
    val devices: Flow<List<CastDeviceEntity>> = dao.observe()
    /** device_id → reachable; absent = not probed yet. */
    val online = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val connected = MutableStateFlow<CastDeviceEntity?>(null)
    /** True once a CAST_PLAY was sent: the remote HUD takes over. */
    val casting = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val heartbeat: StateFlow<Heartbeat?> = engine.heartbeat

    /** Sheet opened: scan the subnet and ping saved devices. */
    fun startScan() {
        scan?.cancel()
        scan = scope.launch {
            launch { runCatching { discovery.discover().collect { d -> dao.upsert(RemoteLogic.fromDiscovery(dao.get(d.deviceId), d)); probe() } } }
            while (true) { probe(); delay(PROBE_MS) }
        }
    }

    fun stopScan() { scan?.cancel(); scan = null }

    private suspend fun probe() {
        val list = devicesSnapshot()
        online.value = list.map { d -> scope.async { d.deviceId to DeviceDiscoveryManager.ping(d.ipAddress, d.port) } }.awaitAll().toMap()
    }

    private suspend fun devicesSnapshot(): List<CastDeviceEntity> = devices.first()

    /** Connect with the saved token, or [pin] for a first pairing. Success needs the TV's first heartbeat: a refused socket never sends one. */
    fun connect(d: CastDeviceEntity, pin: String?, onResult: (Boolean) -> Unit = {}) {
        scope.launch {
            busy.value = true; error.value = null
            val ok = runCatching {
                engine.connect(scope, d.ipAddress, d.port, d.pairToken, pin) { t -> scope.launch { dao.upsert(dao.get(d.deviceId)?.copy(pairToken = t) ?: d.copy(pairToken = t)) } }
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) { engine.heartbeat.filterNotNull().first() } != null
            }.getOrElse { DiagLog.log("cast") { "connect failed: ${it.javaClass.simpleName}" }; false }
            if (ok) {
                connected.value = d
                dao.get(d.deviceId)?.let { dao.upsert(it.copy(lastConnectedTimestamp = System.currentTimeMillis())) }
            } else {
                engine.close()
                error.value = if (d.pairToken == null && pin == null) "Enter the PIN shown on the TV" else "Could not connect. Check that the TV is on. After five wrong PINs, wait 30 seconds and enter the new PIN."
            }
            busy.value = false
            onResult(ok)
        }
    }

    /** Hand the current stream to the TV at [positionMs]. */
    fun cast(req: StreamRequest, positionMs: Long) {
        scope.launch {
            val sent = engine.send(CastCommand.Play(req.uri, req.headers, positionMs, null, req.subtitles, req.title))
            casting.value = sent
            if (!sent) error.value = "Lost the TV connection. Try again."
        }
    }

    fun seek(ms: Long) { scope.launch { engine.send(CastCommand.Seek(ms)) } }
    fun volume(delta: Float) { scope.launch { engine.send(CastCommand.Volume(delta)) } }
    fun pause() { scope.launch { engine.send(CastCommand.Pause) } }
    fun resume() { scope.launch { engine.send(CastCommand.Resume) } }

    fun setFavorite(d: CastDeviceEntity, fav: Boolean) { scope.launch { dao.upsert(d.copy(isFavorite = fav)) } }
    fun forget(d: CastDeviceEntity) { scope.launch { dao.forget(d.deviceId) } }

    /** Stop button: pause the TV, then drop the link. */
    fun stop() { scope.launch { engine.send(CastCommand.Pause); engine.close(); connected.value = null; casting.value = false } }

    /** Activity is going away: stop probing and free the socket client. */
    fun release() { stopScan(); engine.shutdown() }

    fun disconnect() {
        scope.launch { engine.close(); connected.value = null; casting.value = false }
    }

    private companion object { const val PROBE_MS = 5_000L; const val CONNECT_TIMEOUT_MS = 3_000L }
}
