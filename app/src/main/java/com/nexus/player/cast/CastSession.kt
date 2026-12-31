package com.nexus.player.cast

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.nexus.player.data.CastDeviceEntity
import com.nexus.player.data.NexusDb
import com.nexus.player.diag.DiagLog
import com.nexus.player.intent.StreamRequest
import com.nexus.player.service.CastShareService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread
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
    private val app = ctx.applicationContext
    private var share: FileShare? = null
    private var sending: Job? = null
    /** File name of a shared phone video, for the remote's title. */
    val castTitle = MutableStateFlow<String?>(null)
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

    /** Hand the current video to the TV at [positionMs]. A file on the phone is served to the TV while the cast lasts. */
    fun cast(req: StreamRequest, positionMs: Long) {
        sending?.cancel()
        sending = scope.launch {
            stopShare()
            val out = if (CastRules.isLocal(req.uri)) shareLocal(req) else req
            if (out == null) { fail("Couldn't share this video with the TV. Check Wi-Fi and open the file again."); return@launch }
            val sent = engine.send(CastCommand.Play(out.uri, out.headers, positionMs, null, out.subtitles, out.title))
            casting.value = sent
            if (!sent) { stopShare(); fail("Lost the TV connection. Try again.") }
        }
    }

    private suspend fun shareLocal(req: StreamRequest): StreamRequest? {
        val tv = connected.value ?: return null
        var started: FileShare? = null
        return try {
            val (files, ip) = withContext(Dispatchers.IO) {
                val uris = listOf(req.uri) + req.subtitles.map { it.uri }.filter(CastRules::isLocal)
                uris.map { phoneFile(app, Uri.parse(it)) } to localAddressTowards(tv.ipAddress, tv.port)
            }
            val s = FileShare(files).also { started = it }
            val urls = s.start(ip)
            share = s
            app.startForegroundService(Intent(app, CastShareService::class.java))
            castTitle.value = req.title ?: files.first().name
            var next = 1
            req.copy(
                uri = urls.first(), headers = emptyMap(), title = castTitle.value,
                subtitles = req.subtitles.map { if (CastRules.isLocal(it.uri)) it.copy(uri = urls[next++]) else it },
            )
        } catch (e: CancellationException) {
            started?.let(::stopAsync)
            throw e
        } catch (e: Exception) {
            DiagLog.log("cast") { "share failed: ${e.javaClass.simpleName}" }
            started?.let(::stopAsync)
            null
        }
    }

    private fun fail(message: String) {
        casting.value = false
        error.value = message
        Toast.makeText(app, message, Toast.LENGTH_LONG).show()
    }

    private fun stopShare() {
        castTitle.value = null
        val s = share ?: return
        share = null
        app.stopService(Intent(app, CastShareService::class.java))
        stopAsync(s)
    }

    /** Ktor's stop blocks for its grace period, so never on the main thread. */
    private fun stopAsync(s: FileShare) { thread { s.stop() } }

    fun seek(ms: Long) { scope.launch { engine.send(CastCommand.Seek(ms)) } }
    fun volume(delta: Float) { scope.launch { engine.send(CastCommand.Volume(delta)) } }
    fun pause() { scope.launch { engine.send(CastCommand.Pause) } }
    fun resume() { scope.launch { engine.send(CastCommand.Resume) } }

    fun setFavorite(d: CastDeviceEntity, fav: Boolean) { scope.launch { dao.upsert(d.copy(isFavorite = fav)) } }
    fun forget(d: CastDeviceEntity) { scope.launch { dao.forget(d.deviceId) } }

    /** Stop button: pause the TV, then drop the link. */
    fun stop() { scope.launch { sending?.cancel(); engine.send(CastCommand.Pause); engine.close(); stopShare(); connected.value = null; casting.value = false } }

    /** Activity is going away: stop probing and free the socket client. */
    fun release() { stopScan(); stopShare(); engine.shutdown() }

    fun disconnect() {
        scope.launch { sending?.cancel(); engine.close(); stopShare(); connected.value = null; casting.value = false }
    }

    private companion object { const val PROBE_MS = 5_000L; const val CONNECT_TIMEOUT_MS = 3_000L }
}
