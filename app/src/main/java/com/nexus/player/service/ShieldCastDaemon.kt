package com.nexus.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.media3.common.util.UnstableApi
import com.nexus.player.MainActivity
import com.nexus.player.cast.CastBus
import com.nexus.player.cast.CastCommand
import com.nexus.player.cast.CastRules
import com.nexus.player.cast.CastServer
import com.nexus.player.cast.Heartbeat
import com.nexus.player.cast.DeviceDiscoveryManager
import com.nexus.player.cast.PairStore
import com.nexus.player.cast.Pairing
import com.nexus.player.diag.DiagLog

/** TV-side receiver: Ktor socket + mDNS advertisement. Starts MainActivity through the normal VIEW intent path for CAST_PLAY. */
@UnstableApi
class ShieldCastDaemon : Service() {
    private var server: CastServer? = null
    private var discovery: DeviceDiscoveryManager? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (server != null) return START_STICKY
        startForegroundCompat()
        val prefs = getSharedPreferences("cast", Context.MODE_PRIVATE)
        val pairing = Pairing(object : PairStore {
            override var token: String?
                get() = prefs.getString("token", null)
                set(v) { prefs.edit().putString("token", v).apply() }
        }, onPinChange = { CastBus.pin.value = it })
        CastBus.pin.value = pairing.pin
        server = CastServer(CastRules.PORT, pairing, ::onCommand) { CastBus.heartbeat ?: Heartbeat(0, 0, false) }.also { it.start() }
        discovery = DeviceDiscoveryManager(this).also { it.register(CastRules.PORT, Build.MODEL ?: "Nexus Player") }
        return START_STICKY
    }

    private fun onCommand(c: CastCommand) {
        if (c is CastCommand.Play) {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(c.streamUrl), this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("headers", c.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
                .putExtra("position", c.startPositionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                .putExtra("title", c.title)
                .putExtra("subs", c.subtitles.map { Uri.parse(it.uri) }.toTypedArray())
                .putExtra("subs.name", c.subtitles.map { it.name ?: "" }.toTypedArray())
            // From the background Android drops this silently unless the user allowed "display over other apps" (SPEC §36 4B).
            if (CastBus.heartbeat == null) DiagLog.log("cast") { "play: overlayAllowed=${android.provider.Settings.canDrawOverlays(this)}" }
            runCatching { startActivity(i) }.onFailure { DiagLog.log("cast") { "start failed: ${it.javaClass.simpleName}" } }
        } else CastBus.commands.tryEmit(c)
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Cast receiver", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Nexus Player cast receiver").build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(ID, n)
    }

    override fun onDestroy() {
        server?.stop(); server = null
        discovery?.unregister(); discovery = null
        CastBus.pin.value = null
        super.onDestroy()
    }

    private companion object { const val CHANNEL = "cast"; const val ID = 8942 }
}
