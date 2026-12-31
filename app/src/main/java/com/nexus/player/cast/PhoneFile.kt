package com.nexus.player.cast

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import java.net.DatagramSocket
import java.net.InetSocketAddress

/** A `content:` or `file:` video as a [SharedFile]. Throws if it cannot be read or its size is unknown. */
fun phoneFile(ctx: Context, uri: Uri): SharedFile {
    val resolver = ctx.contentResolver
    fun descriptor() = resolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException()
    val length = descriptor().use { it.statSize }
    if (length < 0) throw FileNotFoundException("unknown size")
    val name = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "video"
    return SharedFile(name, resolver.getType(uri), length) { from ->
        ParcelFileDescriptor.AutoCloseInputStream(descriptor()).also { it.channel.position(from) }
    }
}

/** This phone's address on the network that reaches [host]. Connecting a UDP socket sends nothing. */
fun localAddressTowards(host: String, port: Int): String = DatagramSocket().use { s ->
    s.connect(InetSocketAddress(host, port))
    s.localAddress.hostAddress ?: error("no local address")
}
