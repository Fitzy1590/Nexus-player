package com.nexus.player.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.nexus.player.MainActivity

/**
 * Phone side: keeps the process, CPU and Wi-Fi awake while [com.nexus.player.cast.FileShare] serves the TV, so the
 * video does not stall when the screen turns off. [com.nexus.player.cast.CastSession] starts and stops it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class) // opens MainActivity
class CastShareService : Service() {
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Casting from this phone", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Casting to your TV").setContentText("Tap to open the remote").setContentIntent(open).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(ID, n)
        if (cpu == null) {
            cpu = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nexus:cast").also { it.acquire(MAX_MS) }
            @Suppress("DEPRECATION") // the low-latency mode that replaces it only applies with the screen on
            val mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(mode, "nexus:cast").also { it.acquire() }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cpu?.let { if (it.isHeld) it.release() }; cpu = null
        wifi?.let { if (it.isHeld) it.release() }; wifi = null
        super.onDestroy()
    }

    private companion object { const val CHANNEL = "cast_share"; const val ID = 8943; const val MAX_MS = 6 * 60 * 60 * 1000L }
}
