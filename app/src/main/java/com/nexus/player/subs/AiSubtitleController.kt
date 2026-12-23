package com.nexus.player.subs

import android.content.Context
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import com.nexus.player.diag.DiagLog
import com.nexus.player.player.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * On-device AI English subtitles (whisper.cpp), opt-in. Only offered when the file has no subtitle track.
 * A silent second ExoPlayer decodes the audio ahead of the playhead, 30 s blocks go through whisper on a
 * background-priority thread, results are cached per item, and the transcriber stops itself if it cannot keep up.
 * Main-thread API; heavy work runs on IO / a dedicated thread.
 */
@UnstableApi
class AiSubtitleController(
    private val ctx: Context,
    private val prefs: Prefs,
    uriKey: String,
    private val playheadMs: () -> Long,
    private val isPlaying: () -> Boolean,
    private val mediaItem: () -> MediaItem?,
    private val headers: Map<String, String>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val store = AiSubtitleStore()
    private var gov = RtfGovernor()
    private val cacheFile = File(File(ctx.filesDir, "ai_subs"), ModelStore.sha1Hex(uriKey.byteInputStream()) + ".txt")
    private val whisperExec = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "ai-subs-whisper")
    }
    private val whisperDispatcher = whisperExec.asCoroutineDispatcher()

    /** "Generate English subtitles?" prompt is showing. */
    var prompt by mutableStateOf(false); private set
    /** Cues from [cueText] should be drawn (running, or loaded from cache). */
    var active by mutableStateOf(false); private set
    var running by mutableStateOf(false); private set
    var cueText by mutableStateOf<String?>(null); private set
    var status by mutableStateOf<String?>(null); private set
    /** Show [status] even with the controls hidden (download, errors). */
    var attention by mutableStateOf(false); private set
    val model: AiModel get() = if (prefs.aiSubModel == 1) AiModel.BASE else AiModel.TINY

    private var job: Job? = null
    private var tickJob: Job? = null
    private var session: FastDecodeSession? = null
    @Volatile private var handle = 0L
    @Volatile private var frontierMs = 0L
    @Volatile private var seekTargetMs = 0L
    private var declined = false

    /** Called once per playback when tracks are known. Cached subtitles load without asking. */
    fun onContent(hasTextTrack: Boolean, englishAudio: Boolean) {
        if (hasTextTrack) return
        scope.launch {
            val cached = withContext(Dispatchers.IO) { runCatching { AiSubtitleStore.parse(cacheFile.readText()) }.getOrNull() }
            if (cached != null && !cached.isEmpty) {
                store.mergeFrom(cached)
                active = true; startTicker()
                say("AI subtitles (saved)", false)
            } else if (englishAudio && prefs.aiSubs && !declined && WhisperNative.available) prompt = true
        }
    }

    fun request() { prompt = false; start() }
    fun dismiss(never: Boolean) { prompt = false; declined = true; if (never) prefs.aiSubs = false }
    fun toggle() { if (running) stopByUser() else request() }

    private fun stopByUser() {
        job?.cancel(); handle.takeIf { it != 0L }?.let { WhisperNative.nAbort(it) }; say("AI subtitles stopped", false)
    }

    private fun say(text: String?, attn: Boolean) {
        status = text; attention = attn && text != null
        if (attn && text != null) scope.launch { delay(10_000); if (status == text) attention = false }
    }

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch { while (isActive) { cueText = if (active) store.cueAt(playheadMs()) else null; delay(200) } }
    }

    private fun start() {
        if (job?.isActive == true) return
        if (!WhisperNative.available) { say("AI subtitles need a 64-bit device", true); return }
        val item = mediaItem() ?: return
        active = true; running = true; startTicker()
        job = scope.launch {
            try { pipeline(item) }
            catch (e: CancellationException) { throw e }
            catch (t: Throwable) { DiagLog.log("aisubs") { "failed ${t.javaClass.simpleName}: ${t.message}" }; say("AI subtitles failed: ${t.message}", true) }
            // A stopped job can finish after its replacement started.
            finally { if (job === coroutineContext[Job]) running = false }
        }
    }

    private suspend fun pipeline(item: MediaItem) {
        gov = RtfGovernor() // a restart must not inherit the last run's "can't keep up" verdict
        val m = model
        val mf = ModelStore.fileFor(ctx.filesDir, m)
        if (!withContext(Dispatchers.IO) { ModelStore.isValid(mf, m) }) download(m, mf)
        say("Loading AI model…", true)
        val h = withContext(whisperDispatcher) { WhisperNative.nInit(mf.absolutePath) }
        if (h == 0L) { mf.delete(); say("AI model failed to load", true); return }
        handle = h
        var s: FastDecodeSession? = null
        try {
            frontierMs = store.nextUncovered(playheadMs()); seekTargetMs = frontierMs
            s = FastDecodeSession(ctx, headers, item, frontierMs).also { session = it }
            val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
            say("AI subtitles starting…", false)
            while (true) {
                s.error?.let { say("AI audio decode failed: $it", true); return }
                while (frontierMs - playheadMs() > LOOKAHEAD_MS) delay(1000)
                val b = s.sink.poll()
                if (b == null) { if (s.sink.finished) break; delay(100); continue }
                if (b.startMs + b.durMs < seekTargetMs - 1000) continue // stale block from before a seek
                val t0 = SystemClock.elapsedRealtime()
                val raw = try {
                    withContext(whisperDispatcher) { WhisperNative.nTranscribe(h, b.pcm, threads) }
                } catch (e: CancellationException) { WhisperNative.nAbort(h); throw e }
                val wall = SystemClock.elapsedRealtime() - t0
                if (raw == null) { say("AI transcription failed", true); return }
                val segs = AiSubtitleStore.clean(raw.toList(), b.startMs)
                store.add(segs, b.startMs, b.startMs + b.durMs)
                frontierMs = b.startMs + b.durMs
                gov.record(b.durMs, wall)
                DiagLog.log("aisubs") { "block start=${b.startMs} audio=${b.durMs}ms wall=${wall}ms rtf=${"%.2f".format(gov.rtf)} segs=${segs.size}" }
                say("AI subtitles · %.2f× real-time (under 1.00 keeps up) · ready to %s".format(gov.rtf, fmt(frontierMs)), false)
                saveCache()
                if (gov.shouldStop(playheadMs(), frontierMs, isPlaying())) {
                    say("AI subtitles stopped: this device can't keep up (%.2f× real-time). Subtitles so far stay.".format(gov.rtf), true); return
                }
                val nu = store.nextUncovered(frontierMs)
                if (nu - frontierMs > 1000) { seekTargetMs = nu; frontierMs = nu; s.seekTo(nu) }
            }
            say("AI subtitles · done (%.2f× real-time)".format(gov.rtf), false)
        } finally {
            s?.release(); session = null
            if (handle == h) handle = 0 // before freeing, so release() cannot abort freed memory
            withContext(NonCancellable + whisperDispatcher) { WhisperNative.nFree(h) }
            withContext(NonCancellable + Dispatchers.IO) { saveCacheNow() }
        }
    }

    /** User seeked: restart decoding at the first uncovered time unless it is already about to be reached. */
    fun onSeek(posMs: Long) {
        val s = session ?: return
        if (job?.isActive != true) return
        val target = store.nextUncovered(posMs)
        if (target in (frontierMs - 5_000)..(frontierMs + 60_000)) return
        seekTargetMs = target; frontierMs = target; s.seekTo(target)
    }

    private suspend fun saveCache() = withContext(Dispatchers.IO) { saveCacheNow() }
    private fun saveCacheNow() {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val tmp = File(cacheFile.parentFile, cacheFile.name + ".tmp")
            tmp.writeText(store.serialize()); tmp.renameTo(cacheFile)
        }
    }

    private suspend fun download(m: AiModel, dest: File) = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        say("Downloading AI model (${m.sizeLabel})…", true)
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        client.newCall(Request.Builder().url(m.url).build()).execute().use { r ->
            if (!r.isSuccessful) error("model download HTTP ${r.code}")
            val body = r.body ?: error("empty model download")
            val total = body.contentLength().takeIf { it > 0 } ?: m.bytes
            var done = 0L; var lastPct = -1
            body.byteStream().use { ins ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        ensureActive()
                        val n = ins.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val pct = (done * 100 / total).toInt()
                        if (pct != lastPct) { lastPct = pct; say("Downloading AI model… $pct%", true) }
                    }
                }
            }
        }
        if (!ModelStore.isValid(part, m)) { part.delete(); error("model checksum mismatch") }
        if (!part.renameTo(dest)) error("could not save model")
    }

    fun release() {
        handle.takeIf { it != 0L }?.let { WhisperNative.nAbort(it) }
        scope.cancel()
        val j = job
        // The job's finally block still needs the whisper thread (nFree), so shut it down only after the job completed.
        if (j != null && !j.isCompleted) j.invokeOnCompletion { whisperExec.shutdown() } else whisperExec.shutdown()
    }

    private fun fmt(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

    companion object { const val LOOKAHEAD_MS = 5 * 60_000L }
}
