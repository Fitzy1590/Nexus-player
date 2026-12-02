package com.nexus.player.media

import android.content.Intent
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Hosts the session that [com.nexus.player.player.PlaybackController] builds around its ExoPlayer, so Media3
 * shows the media notification / lock-screen controls and keeps the process foreground while audio plays.
 * The player stays owned by the controller; this service never creates or releases it.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        current?.let { if (it !in sessions) addSession(it) }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = current

    companion object {
        /** Session of the active controller; null when nothing is playing. Main thread only. */
        var current: MediaSession? = null
    }
}
