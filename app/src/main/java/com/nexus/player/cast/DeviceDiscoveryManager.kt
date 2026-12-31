package com.nexus.player.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import kotlin.coroutines.resume

data class DiscoveredDevice(val deviceId: String, val displayName: String, val ip: String, val port: Int)

/** mDNS `_nexusplayer._tcp`: TV registers, phone discovers (SPEC §24 C1). */
class DeviceDiscoveryManager(ctx: Context) {
    private val app = ctx.applicationContext
    private val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val resolveLock = Mutex() // NsdManager allows one resolve at a time
    private var regListener: NsdManager.RegistrationListener? = null

    /** TV side. The `id` attribute is a stable UUID so phones re-match a device after its IP changes. */
    fun register(port: Int, name: String) {
        val prefs = app.getSharedPreferences("cast", Context.MODE_PRIVATE)
        val id = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }
        val info = NsdServiceInfo().apply {
            serviceName = name; serviceType = CastRules.SERVICE_TYPE; setPort(port); setAttribute("id", id)
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(s: NsdServiceInfo, e: Int) {}
            override fun onUnregistrationFailed(s: NsdServiceInfo, e: Int) {}
            override fun onServiceRegistered(s: NsdServiceInfo) {}
            override fun onServiceUnregistered(s: NsdServiceInfo) {}
        }
        regListener = l
        nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
    }

    fun unregister() { regListener?.let { runCatching { nsd.unregisterService(it) } }; regListener = null }

    /** Phone side: emits each resolved device; stops discovery when the collector (the sheet) goes away. */
    fun discover(): Flow<DiscoveredDevice> = callbackFlow {
        val scope = this
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { close() }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onServiceFound(s: NsdServiceInfo) {
                scope.launch { resolve(s)?.let { trySend(it) } }
            }
        }
        // Wi-Fi drops multicast (mDNS) unless a MulticastLock is held; without it the TV is never found.
        val wifi = app.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val lock = wifi.createMulticastLock("nexus:cast-discovery").apply { setReferenceCounted(false); acquire() }
        nsd.discoverServices(CastRules.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        awaitClose { runCatching { nsd.stopServiceDiscovery(l) }; if (lock.isHeld) lock.release() }
    }

    @Suppress("DEPRECATION") // resolveService is deprecated on API 34+ but still works; verify on a 34+ device (device-discovery.md)
    private suspend fun resolve(s: NsdServiceInfo): DiscoveredDevice? = resolveLock.withLock {
        withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { cont ->
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(i: NsdServiceInfo, e: Int) { if (cont.isActive) cont.resume(null) }
                    override fun onServiceResolved(i: NsdServiceInfo) {
                        val ip = i.host?.hostAddress
                        val id = i.attributes["id"]?.toString(Charsets.UTF_8)
                        if (cont.isActive) cont.resume(if (ip == null || id == null) null else DiscoveredDevice(id, i.serviceName, ip, i.port))
                    }
                })
            }
        }
    }

    companion object {
        /** TCP connect probe for the Online/Offline dot. */
        suspend fun ping(ip: String, port: Int, timeoutMs: Int = 800): Boolean = withContext(Dispatchers.IO) {
            runCatching { Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs) }; true }.getOrDefault(false)
        }
    }
}
