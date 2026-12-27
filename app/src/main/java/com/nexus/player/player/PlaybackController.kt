package com.nexus.player.player

import android.app.Activity
import android.os.Build
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import com.nexus.player.media.DiskBufferDataSource
import com.nexus.player.media.FallbackPolicy
import com.nexus.player.media.RetryPolicy
import com.nexus.player.media.seek.TrickplaySprites
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import com.nexus.player.afr.FrameRateEstimator
import com.nexus.player.afr.FrameRateMatcher
import com.nexus.player.afr.Mode
import com.nexus.player.audio.DspEngine
import com.nexus.player.audio.DspParams
import com.nexus.player.audio.Preset
import com.nexus.player.data.NexusDb
import com.nexus.player.data.PlaybackState
import com.nexus.player.diag.DiagLog
import com.nexus.player.intent.IntentParser
import com.nexus.player.intent.StreamRequest
import com.nexus.player.subs.AiSubtitleController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
class PlaybackController(
    private val activity: Activity,
    val request: StreamRequest,
    /** Called once when the item plays to the end. */
    private val onCompleted: () -> Unit = {},
) {
    val prefs = Prefs(activity)
    private val startTunneled = prefs.tunneling && isNeutral(prefs.dsp) && prefs.globalSpeed == 1f // tunneled/passthrough sinks ignore speed
    private val dsp = DspEngine().apply { params = prefs.dsp; bypass = startTunneled }
    private val governor = PlayerFactory.loadControl(activity, prefs.bufferMin * 60_000)
    private val forcePcm = java.util.concurrent.atomic.AtomicBoolean(!(prefs.passthroughAuto && prefs.globalSpeed == 1f)) // PCM-only sink (passthrough blocked) at runtime-changeable state
    private var passthroughRetried = false
    private var pcmUnavailable = false // set once Exo proved this audio has no PCM decoder: speed ≠ 1× cannot work
    private val disk = DiskBufferDataSource.Store.open(activity.cacheDir, prefs.diskBufferGb)
    val player: ExoPlayer = PlayerFactory.create(activity, dsp, request.headers, governor, true, tunneled = startTunneled, forcePcm = forcePcm, parallel = prefs.parallelDownload, disk = disk)
    private val dao = NexusDb.get(activity).playbackState()
    private val key = NexusDb.keyFor(request.uri)
    private var saved: PlaybackState? = null
    private var tracksRestored = false
    private var retryAttempt = 0
    private var retryJob: kotlinx.coroutines.Job? = null

    var dspParams by mutableStateOf(dsp.params); private set
    /** True when the sink skips DSP: bitstream passthrough or tunneled playback. */
    var passthrough by mutableStateOf(startTunneled); private set
    /** Auto-tunnel: on while DSP is neutral, off (PCM + DSP) as soon as any DSP is engaged. */
    var tunneled by mutableStateOf(startTunneled); private set
    /** Compressed audio in the sink: DSP truly unavailable. */
    var bitstream by mutableStateOf(false); private set
    val displayHdr: String = hdrLabel(currentDisplay()?.hdrCapabilities?.supportedHdrTypes)
    var resumePrompt by mutableStateOf<PlaybackState?>(null); private set
    var speed by mutableFloatStateOf(prefs.globalSpeed); private set
    var perItemSpeed by mutableStateOf(false); private set
    var decoderName by mutableStateOf("—"); private set
    var bandwidthBps by mutableLongStateOf(0L); private set
    var displayHz by mutableFloatStateOf(0f); private set
    var error by mutableStateOf<String?>(null); private set
    /** Non-blocking message (e.g. a short addon clip ended); the UI shows it until Back. */
    var notice by mutableStateOf<String?>(null); private set
    private var pendingResumeMs: Long? = null
    private var resumeChecked = false
    /** True when the resume position was handed to the player before prepare (no second load from a later seek). */
    private var preSeeked = false
    private var released = false
    /** Observable copies so the track panel recomposes when tracks or selection change. */
    var tracks by mutableStateOf(Tracks.EMPTY); private set
    /** Video zoom 1.0–3.0 (PlayerScreen pinch / reset); restored and saved per item. */
    var zoom by mutableFloatStateOf(1f)
    var trackParams by mutableStateOf(player.trackSelectionParameters); private set
    /** On-device AI English subtitles (opt-in; offered only when the file has no subtitle track). */
    val aiSubs = AiSubtitleController(activity, prefs, key, { player.currentPosition }, { player.isPlaying }, { player.currentMediaItem }, request.headers)
    private var aiOffered = false

    private val stats = com.nexus.player.diag.SessionStats()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) save() }
        override fun onPlaybackStateChanged(state: Int) {
            DiagLog.log("player") { "state=$state" }
            if (state == Player.STATE_READY && retryAttempt > 0) { retryAttempt = 0; notice = null }
            if (state == Player.STATE_READY) logSeekLatency("ready")
            if (state == Player.STATE_BUFFERING && governor.stall.stalling) DiagLog.log("buffer") { "stall #${governor.stall.stalls} resumeAhead=${governor.stall.targetMs}ms ahead=${player.bufferedPosition - player.currentPosition}ms" }
            if (state == Player.STATE_ENDED) onEnded()
        }
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val d = player.duration
            if (resumeChecked || d == C.TIME_UNSET) return
            resumeChecked = true
            val s = saved
            // Same key, different media (addon placeholder vs real file): a saved position would seek past the end.
            if (s != null && s.durationMs > 0 && kotlin.math.abs(d - s.durationMs) > s.durationMs / 10) {
                DiagLog.log("player") { "resume ignored: duration $d != saved ${s.durationMs}" }
                pendingResumeMs = null
                if (preSeeked) player.seekTo(0)
                if (resumePrompt != null) { resumePrompt = null; player.play() }
            } else pendingResumeMs?.let { player.seekTo(it) }
            pendingResumeMs = null
        }
        override fun onRenderedFirstFrame() = logSeekLatency("first-frame")
        override fun onTracksChanged(tracks: Tracks) {
            this@PlaybackController.tracks = tracks
            if (!aiOffered && !tracks.isEmpty) {
                aiOffered = true
                val lang = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)?.language
                aiSubs.onContent(
                    hasTextTrack = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT },
                    englishAudio = lang == null || lang == "und" || lang.startsWith("en", ignoreCase = true),
                )
            }
            if (!tracksRestored && !tracks.isEmpty) restoreTracks(tracks)
            val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            if (FallbackPolicy.audioUnplayable(audio.size, audio.any { it.isSelected }, C.TRACK_TYPE_AUDIO in player.trackSelectionParameters.disabledTrackTypes)) {
                DiagLog.log("player") { "no renderable audio ${audio.map { it.getTrackFormat(0).sampleMimeType }} pcmOnly=${forcePcm.get()}" }
                // No PCM decoder (e.g. E-AC3/Atmos on Shield): allow bitstream passthrough once, at 1.00x (the sink ignores speed).
                if (forcePcm.get() && !passthroughRetried) android.os.Handler(android.os.Looper.getMainLooper()).post { retryWithPassthrough() }
                else notice = "No playable audio track (${audio.mapNotNull { it.getTrackFormat(0).sampleMimeType }.distinct().joinToString()})."
            }
        }
        override fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) { trackParams = parameters }
        override fun onPlayerError(e: PlaybackException) {
            DiagLog.log("player") { "error ${e.errorCodeName}: ${e.message} cause=${e.cause}" }
            // A paused or slow live stream fell out of the server's window: rejoin at the live edge.
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { player.seekToDefaultPosition(); player.prepare(); return }
            if (RetryPolicy.shouldRetry(e.errorCode, retryAttempt)) {
                val delayMs = RetryPolicy.delayMs(retryAttempt++)
                DiagLog.log("player") { "network retry $retryAttempt/${RetryPolicy.MAX_ATTEMPTS} in ${delayMs}ms" }
                notice = "Connection lost. Retrying ($retryAttempt/${RetryPolicy.MAX_ATTEMPTS})…"
                retryJob = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch { delay(delayMs); player.prepare() } // keeps playWhenReady: a retry must not un-pause a backgrounded player
                return
            }
            // Surface the HTTP status (and server body type) even when diagnostic logging is off.
            val http = generateSequence(e.cause) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
            val detail = http?.let {
                val body = String(it.responseBody, Charsets.UTF_8).replace(Regex("\\s+"), " ").take(160)
                com.nexus.player.diag.Redactor.redact("HTTP ${it.responseCode} from ${it.dataSpec.uri.host} @byte ${it.dataSpec.position} body=$body")
            }
            error = "${e.errorCodeName}\n${detail ?: e.message ?: ""}"
        }
    }

    /** Exo STATE_ENDED. */
    private fun onEnded() {
        if (player.playbackState != Player.STATE_ENDED) return // stale: a rejected resume already seeked back to 0
        // Addon placeholders ("not cached", "downloading"…) are short clips whose message is the video itself:
        // stay on the last frame instead of bouncing straight back to the caller.
        if (durationMs in 1 until SHORT_CLIP_MS) {
            notice = "Clip ended (${durationMs / 1000}s). If this is an addon message, press Back to return."
            DiagLog.log("player") { "short clip ended dur=$durationMs engine=exo" }
        } else { save(completed = true); onCompleted() }
    }

    private var audioEnc = -1
    private var rateWall = 0L
    private var ratePos = 0L
    private fun rebaseRate() { rateWall = android.os.SystemClock.elapsedRealtime(); ratePos = player.currentPosition }

    private val analytics = object : AnalyticsListener {
        override fun onIsPlayingChanged(t: AnalyticsListener.EventTime, isPlaying: Boolean) = rebaseRate()
        override fun onPositionDiscontinuity(t: AnalyticsListener.EventTime, o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
            rebaseRate()
            if (reason == Player.DISCONTINUITY_REASON_SEEK) aiSubs.onSeek(n.positionMs)
        }
        override fun onPlaybackParametersChanged(t: AnalyticsListener.EventTime, p: androidx.media3.common.PlaybackParameters) {
            DiagLog.log("audio") { "playbackParameters speed=${p.speed}" }
            rebaseRate()
        }
        override fun onAudioTrackInitialized(t: AnalyticsListener.EventTime, c: AudioSink.AudioTrackConfig) {
            audioEnc = c.encoding
            bitstream = !Util.isEncodingLinearPcm(c.encoding)
            passthrough = tunneled || bitstream
            DiagLog.log("audio") { "track enc=${c.encoding} sr=${c.sampleRate} passthrough=$passthrough" }
            if (bitstream && speed != 1f) android.os.Handler(android.os.Looper.getMainLooper()).post { speedNeedsPcm() }
            applyVolume()
        }
        override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, name: String, initMs: Long, durMs: Long) {
            decoderName = name
            DiagLog.log("video") { "decoder=$name" }
        }
        override fun onVideoInputFormatChanged(t: AnalyticsListener.EventTime, f: Format, e: DecoderReuseEvaluation?) {
            DiagLog.log("video") { "format ${f.width}x${f.height} ${f.sampleMimeType} fps=${f.frameRate}" }
            if (prefs.afr) {
                applyAfr(f.frameRate)
                // No fps in the container (VFR / some TS): measure it from rendered frames, once.
                if (f.frameRate == Format.NO_VALUE.toFloat() && !afrApplied && fpsProbe == null) startFpsProbe()
            }
        }
        override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, dropped: Int, elapsedMs: Long) {
            stats.onDropped(dropped)
            DiagLog.log("video") { "dropped=$dropped in ${elapsedMs}ms pos=${t.currentPlaybackPositionMs}" }
        }
        override fun onAudioUnderrun(t: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
            stats.onUnderrun()
            DiagLog.log("audio") { "underrun buf=${bufferSizeMs}ms sinceFeed=${elapsedSinceLastFeedMs}ms pos=${t.currentPlaybackPositionMs}" }
        }
        override fun onBandwidthEstimate(t: AnalyticsListener.EventTime, loadMs: Int, bytes: Long, bitrate: Long) {
            bandwidthBps = bitrate
        }
    }

    val positionMs: Long get() = player.currentPosition
    val bufferedMs: Long get() = player.bufferedPosition
    /** Buffered-ahead target (ms) while recovering from a stall, else 0 (initial loads and seeks excluded). */
    val stallResumeAheadMs: Long get() = if (governor.stall.stalling && player.playbackState == Player.STATE_BUFFERING) governor.requiredAheadMs() else 0L
    val playing: Boolean get() = player.isPlaying
    /** A pause that arrives while the saved state is still loading must survive [start]. */
    private var pauseRequested = false
    fun play() { pauseRequested = false; player.play() }
    fun pause() { pauseRequested = true; player.pause() }

    private var sprites: TrickplaySprites? = null
    private var spritesTried = false

    /** Starts local-file thumbnail generation once the duration is known; idempotent. */
    fun startSprites() {
        if (spritesTried || durationMs <= 0) return
        spritesTried = true
        val u = android.net.Uri.parse(request.uri)
        if (u.scheme == "file" || u.scheme == "content") sprites = TrickplaySprites(activity, u, durationMs).also { it.start() }
    }

    fun spriteAt(ms: Long): android.graphics.Bitmap? = sprites?.frameAt(ms)

    /** Bitstream passthrough cannot change speed (the sink ignores it, so the clock stays 1×): re-prepare with PCM output (FFmpeg decodes E-AC3/DTS/TrueHD). */
    private fun speedNeedsPcm() {
        if (speed == 1f) return
        if (!forcePcm.getAndSet(true)) {
            DiagLog.log("player") { "speed needs PCM: re-preparing Exo with passthrough blocked" }
            val pos = player.currentPosition
            player.stop(); player.prepare(); player.seekTo(pos) // keeps playWhenReady: a paused video stays paused
            return
        }
        notice = "Speed needs PCM audio: staying at 1.00× (set Passthrough to Off for speed)."
        setSpeed(1f, true)
    }

    private fun retryWithPassthrough() {
        passthroughRetried = true
        pcmUnavailable = true
        forcePcm.set(false)
        notice = "No PCM decoder for this audio: using passthrough at 1.00× speed."
        if (speed != 1f) setSpeed(1f, true)
        val pos = player.currentPosition
        player.stop(); player.prepare(); player.seekTo(pos)
    }

    // Periodic progress save so a crash / force-stop / power-off loses at most 10 s.
    private val autosave = CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
        while (true) {
            delay(AUTOSAVE_MS)
            if (playing) save()
        }
    }

    fun start() {
        DiagLog.log("intent") { "uri=${request.uri} mime=${request.mimeType} headers=${request.headers.keys}" }
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        // English audio + subtitles by default; saved per-item choices still override in restoreTracks.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage("en").setPreferredTextLanguage("en").build()
        player.setMediaItem(
            MediaItem.Builder().setUri(request.uri).setMimeType(mimeHint(request.mimeType))
                .setSubtitleConfigurations(sideloadedSubtitles())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(request.title).build()).build(),
        )
        applyVolume()
        displayHz = currentDisplay()?.mode?.refreshRate ?: 0f
        ioScope.launch {
            val s = dao.get(key)
            withContext(Dispatchers.Main) {
                if (released) return@withContext
                saved = s
                s?.speed?.let { speed = Prefs.snapSpeed(it); perItemSpeed = true }
                s?.zoom?.let { zoom = it.coerceIn(1f, 3f) }
                player.setPlaybackSpeed(speed)
                val resume = NexusDb.shouldResume(s)
                if (request.startPositionMs > 0) player.seekTo(request.startPositionMs) // caller's progress wins
                else if (resume) {
                    // Known duration: start loading at the resume point. Unknown (live): wait for the timeline as before.
                    if (s!!.durationMs > 0) { preSeeked = true; player.seekTo(s.positionMs) }
                    else if (prefs.autoResume) pendingResumeMs = s.positionMs
                    if (!prefs.autoResume) resumePrompt = s
                }
                player.prepare()
                player.playWhenReady = resumePrompt == null && !pauseRequested
            }
        }
    }

    /** Caller-supplied subtitle files; entries without a known extension are skipped (Media3 needs a MIME type). */
    private fun sideloadedSubtitles(): List<MediaItem.SubtitleConfiguration> =
        request.subtitles.mapNotNull { s ->
            val mime = IntentParser.subtitleMime(s.uri) ?: run { DiagLog.log("subs") { "skipped (unknown type)" }; return@mapNotNull null }
            MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(s.uri)).setMimeType(mime).setLabel(s.name).build()
        }

    fun retry() {
        retryJob?.cancel()
        retryAttempt = 0
        error = null
        player.prepare()
        player.play()
    }

    fun answerResume(resume: Boolean) {
        resumePrompt?.let {
            if (!resume) { if (preSeeked) player.seekTo(0) } else if (!preSeeked) player.seekTo(it.positionMs)
        }
        resumePrompt = null
        player.play()
    }

    var subtitleStyle by mutableStateOf(prefs.subtitle); private set
    fun updateSubtitle(s: SubtitleStyle) {
        subtitleStyle = s.clamped(); prefs.subtitle = subtitleStyle
    }

    /** Copies a user TTF/OTF into app storage and applies it; false if the file is not a readable font. */
    suspend fun importSubtitleFont(uri: android.net.Uri): Boolean {
        val (path, family) = withContext(Dispatchers.IO) { runCatching { SubtitleFonts.import(activity, uri) }.getOrNull() } ?: return false
        updateSubtitle(subtitleStyle.copy(fontFile = path, fontFamily = family))
        return true
    }

    fun clearSubtitleFont() {
        SubtitleFonts.clear(activity)
        updateSubtitle(subtitleStyle.copy(fontFile = null, fontFamily = null))
    }

    fun updateDsp(p: DspParams) {
        dspParams = p
        dsp.params = p // atomic swap; audio thread rebuilds coefficients on next buffer
        prefs.dsp = p
        val want = prefs.tunneling && isNeutral(p) && speed == 1f
        if (want != tunneled) {
            tunneled = want; dsp.bypass = want; passthrough = want || bitstream
            (player.trackSelector as androidx.media3.exoplayer.trackselection.DefaultTrackSelector).let { it.parameters = it.buildUponParameters().setTunnelingEnabled(want).build() }
        }
        applyVolume()
    }

    /** ±delta in 0..2 (0–200 %). */
    fun nudgeVolume(delta: Float) =
        updateDsp(dspParams.copy(volume = ((dspParams.volume + delta) * 100).let { Math.round(it) / 100f }.coerceIn(0f, 2f)))

    /** DSP gain is bypassed in passthrough, so fall back to player volume (≤100 %). */
    private fun applyVolume() {
        player.volume = if (passthrough) dspParams.volume.coerceAtMost(1f) else 1f
    }

    val stepMs: Long get() = prefs.seekStepSec * 1000L

    val durationMs: Long get() = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L

    fun seekBy(direction: Int) = seekTo(positionMs + stepMs * direction)

    /** Short hops decode exactly; long jumps snap to the nearest keyframe so 4K seeks land instantly. */
    fun seekTo(targetMs: Long) {
        val max = durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        val t = targetMs.coerceIn(0L, max)
        val far = kotlin.math.abs(t - player.currentPosition) >= LONG_JUMP_MS
        player.setSeekParameters(seekParams(t - player.currentPosition))
        DiagLog.log("seek") { "to=$t far=$far inBuffer=${t in (player.currentPosition - PlayerFactory.BACK_BUFFER_MS)..player.bufferedPosition} aheadMs=${player.bufferedPosition - player.currentPosition}" }
        seekStartedAt = android.os.SystemClock.elapsedRealtime()
        player.seekTo(t)
        // The parameter is sticky: internal seeks (speed/passthrough re-prepare, resume, start over) must stay exact.
        player.setSeekParameters(SeekParameters.EXACT)
    }

    fun setSpeed(requested: Float, thisItemOnly: Boolean) {
        var s = Prefs.snapSpeed(requested)
        if (s != 1f && pcmUnavailable) { notice = "Speed unavailable: this audio has no PCM decoder."; s = 1f }
        speed = s
        perItemSpeed = thisItemOnly
        if (s != 1f) {
            if (tunneled) {
                tunneled = false; dsp.bypass = false; passthrough = bitstream
                (player.trackSelector as androidx.media3.exoplayer.trackselection.DefaultTrackSelector).let { it.parameters = it.buildUponParameters().setTunnelingEnabled(false).build() }
                applyVolume()
            }
            if (bitstream) speedNeedsPcm()
        }
        player.setPlaybackSpeed(s)
        if (!thisItemOnly) prefs.globalSpeed = s
        save()
    }

    fun selectTrack(type: Int, group: Tracks.Group?) {
        val b = player.trackSelectionParameters.buildUpon()
        if (group == null) b.setTrackTypeDisabled(type, true)
        else b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        player.trackSelectionParameters = b.build()
        save()
    }

    private fun selectedId(type: Int): String? = player.currentTracks.groups
        .firstOrNull { it.type == type && it.isSelected }
        ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).id } }

    private fun restoreTracks(tracks: Tracks) {
        tracksRestored = true
        val s = saved ?: return
        val b = player.trackSelectionParameters.buildUpon()
        fun find(type: Int, id: String?) = id?.let {
            tracks.groups.firstOrNull { g -> g.type == type && (0 until g.length).any { i -> g.getTrackFormat(i).id == id } }
        }
        find(C.TRACK_TYPE_AUDIO, s.audioTrackId)?.let { b.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
        if (s.subtitleTrackId == PlaybackState.SUBS_OFF) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else find(C.TRACK_TYPE_TEXT, s.subtitleTrackId)?.let { b.setOverrideForType(TrackSelectionOverride(it.mediaTrackGroup, 0)) }
        player.trackSelectionParameters = b.build()
    }

    fun save(completed: Boolean = false) {
        val dur = durationMs
        val pos = positionMs
        if (pos <= 0 && !completed) return
        // Before the duration is known, keep the stored one: the next resume depends on it.
        if (!completed && dur <= 0 && !resumeChecked && (saved?.durationMs ?: 0L) > 0) return
        if (dur in 1 until SHORT_CLIP_MS) return // never let a placeholder clip overwrite the real item's progress
        val state = PlaybackState(
            mediaKey = key, positionMs = if (completed) 0 else pos, durationMs = dur,
            completed = completed || (dur > 0 && pos >= dur * 0.95),
            audioTrackId = selectedId(C.TRACK_TYPE_AUDIO), subtitleTrackId = PlaybackState.textTrackToSave(C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes, selectedId(C.TRACK_TYPE_TEXT)),
            speed = if (perItemSpeed) speed else null, updatedAt = System.currentTimeMillis(),
            zoom = zoom.takeIf { it != 1f },
        )
        ioScope.launch { dao.upsert(state) }
    }

    private fun currentDisplay(): Display? =
        if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay

    private var afrApplied = false
    @Volatile private var fpsProbe: FrameRateEstimator? = null
    private val frameListener = object : androidx.media3.exoplayer.video.VideoFrameMetadataListener {
        override fun onVideoFrameAboutToBeRendered(presentationTimeUs: Long, releaseTimeNs: Long, format: Format, mediaFormat: android.media.MediaFormat?) {
            val fps = fpsProbe?.onFrame(presentationTimeUs) ?: return
            fpsProbe = null
            DiagLog.log("afr") { "measured fps=$fps" }
            // Called on the playback thread; player methods must run on the main thread.
            val listener = this
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (released) return@post
                player.clearVideoFrameMetadataListener(listener)
                applyAfr(fps)
            }
        }
    }
    private fun startFpsProbe() {
        fpsProbe = FrameRateEstimator()
        player.setVideoFrameMetadataListener(frameListener)
    }

    /** Mode switch only; Media3 already calls Surface.setFrameRate for seamless changes. */
    private fun applyAfr(fps: Float) {
        if (fps == Format.NO_VALUE.toFloat()) return
        val d = currentDisplay() ?: return
        val cur = d.mode
        fun m(x: Display.Mode) = Mode(x.modeId, x.physicalWidth, x.physicalHeight, x.refreshRate)
        val pick = FrameRateMatcher.pick(d.supportedModes.map(::m), m(cur), fps) ?: return
        DiagLog.log("afr") { "fps=$fps current=${cur.refreshRate} -> ${pick.refresh}" }
        activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = pick.id }
        afrApplied = true
        displayHz = pick.refresh
    }

    fun diagnosticState(): String = buildString {
        appendLine("uri=${request.uri}")
        appendLine("headers=${request.headers.keys}")
        appendLine("state=${player.playbackState} pos=${player.currentPosition} dur=${player.duration}")
        appendLine("video=${player.videoFormat} decoder=$decoderName")
        appendLine("audio=${player.audioFormat} passthrough=$passthrough")
        appendLine("dsp=$dspParams speed=$speed displayHz=$displayHz bw=$bandwidthBps")
        val wall = android.os.SystemClock.elapsedRealtime() - rateWall
        val measured = if (player.isPlaying && wall > 2000) "%.3f".format((player.currentPosition - ratePos).toFloat() / wall) else "n/a"
        appendLine("playerSpeed=${player.playbackParameters.speed} audioTrackEnc=$audioEnc measuredRate=$measured (media s per wall s since last seek/pause/speed change, ${wall}ms window)")
        appendLine("engine=exo bufferMin=${prefs.bufferMin} cacheBytes=${PlayerFactory.cacheBytes(activity)} backMs=${PlayerFactory.BACK_BUFFER_MS} parallel=${prefs.parallelDownload} diskGb=${prefs.diskBufferGb} diskAheadMb=${disk?.aheadBytes?.div(1_000_000) ?: 0} critical=${governor.critical}")
        appendLine(stats.summary(player.currentPosition, governor.stall.stalls, decoderName, displayHz, com.nexus.player.diag.SessionStats.gcCount()))
        appendLine("error=$error")
    }

    /** Result for the launching app; call before finish(). */
    fun resultIntent(completed: Boolean): android.content.Intent =
        com.nexus.player.intent.IntentParser.resultIntent(positionMs, durationMs, completed, request.uri)

    fun onTrimMemory(level: Int) {
        DiagLog.log("governor") { "trim level=$level critical=${level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL}" }
        governor.onTrimMemory(level)
    }

    private var seekStartedAt = 0L

    /** Device-test aid: ms from a seek request to the player reporting READY / the first rendered frame. */
    private fun logSeekLatency(stage: String) {
        val t = seekStartedAt
        if (t == 0L) return
        DiagLog.log("seek") { "latency stage=$stage ms=${android.os.SystemClock.elapsedRealtime() - t}" }
        if (stage == "first-frame") { stats.onSeekLatency(android.os.SystemClock.elapsedRealtime() - t); seekStartedAt = 0L }
    }

    fun release() {
        if (released) return
        autosave.cancel()
        retryJob?.cancel()
        save()
        sprites?.release()
        aiSubs.release()
        // Hand the display back to the system's UI mode (the Shield would otherwise stay at the film rate).
        if (afrApplied) runCatching { activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = 0 } }
        released = true
        player.release()
        disk?.release()
    }

    companion object {
        const val LONG_JUMP_MS = 15_000L
        const val FWD_SNAP_MS = 5_000L
        const val BACK_SNAP_MS = 5_000L

        /** Hops ≥5 s land on a keyframe (no pre-roll decode): forward on the next (never steps back), backward on the previous (never steps forward), ≥15 s back on the closest; shorter ones stay exact. */
        fun seekParams(deltaMs: Long): SeekParameters = when {
            deltaMs >= FWD_SNAP_MS -> SeekParameters.NEXT_SYNC
            -deltaMs >= LONG_JUMP_MS -> SeekParameters.CLOSEST_SYNC
            -deltaMs >= BACK_SNAP_MS -> SeekParameters.PREVIOUS_SYNC
            else -> SeekParameters.EXACT
        }
        const val AUTOSAVE_MS = 10_000L
        const val SHORT_CLIP_MS = 60_000L

        fun isDvProfile5(codecs: String?): Boolean = codecs?.let { Regex("^dv(he|h1)\\.05\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) } == true

        /** No DSP stage active and gain ≤100 % (player volume suffices) → safe to tunnel. */
        fun isNeutral(p: DspParams) = p.preset == Preset.FLAT && p.voiceBoostDb == 0f && p.clarity == 0f && p.audioDelayMs == 0 && p.volume <= 1f
        private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Display HDR types (Display.HdrCapabilities constants) → label; empty/absent = SDR only. */
        fun hdrLabel(types: IntArray?): String {
            val names = (types ?: intArrayOf()).sorted().mapNotNull {
                when (it) { 1 -> "DV"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> null }
            }
            return if (names.isEmpty()) "SDR only" else names.joinToString(" · ")
        }

        fun mimeHint(type: String?): String? = when (type?.lowercase()) {
            "application/x-mpegurl", "application/vnd.apple.mpegurl" -> MimeTypes.APPLICATION_M3U8
            "application/dash+xml" -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }
}
