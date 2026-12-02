package com.nexus.player.player

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

/**
 * User subtitle fonts (TTF/OTF) copied into app storage, so Exo can `Typeface.createFromFile` them and
 * mpv/libass can load them via `sub-fonts-dir` + `sub-font` (which matches the family name, not the file name).
 */
object SubtitleFonts {
    const val MAX_BYTES = 20 * 1024 * 1024

    fun dir(ctx: Context): File = File(ctx.filesDir, "subfonts")

    /** Copies [uri] in, replacing any previous font. Returns (path, family) or null if it is not a readable TTF/OTF. */
    fun import(ctx: Context, uri: Uri): Pair<String, String>? {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { s ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (out.size() <= MAX_BYTES) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n) }
            out.toByteArray()
        } ?: return null
        if (bytes.size > MAX_BYTES) return null
        val family = familyName(bytes) ?: return null
        val d = dir(ctx)
        d.listFiles()?.forEach { it.delete() }
        d.mkdirs()
        val ext = if (bytes.copyOfRange(0, 4).contentEquals("OTTO".toByteArray())) "otf" else "ttf"
        val f = File(d, "sub.$ext").apply { writeBytes(bytes) }
        return f.path to family
    }

    fun clear(ctx: Context) { dir(ctx).listFiles()?.forEach { it.delete() } }

    /**
     * Family name from an sfnt `name` table: typographic family (ID 16) preferred over family (ID 1);
     * Windows Unicode (platform 3, UTF-16BE) preferred over Mac Roman (platform 1). Null if not TTF/OTF.
     */
    fun familyName(bytes: ByteArray): String? = runCatching {
        val b = ByteBuffer.wrap(bytes)
        val tag = b.getInt(0)
        if (tag != 0x00010000 && tag != 0x4F54544F /* OTTO */ && tag != 0x74727565 /* true */) return null
        val numTables = b.getShort(4).toInt() and 0xFFFF
        val nameOffset = (0 until numTables).map { 12 + it * 16 }
            .firstOrNull { b.getInt(it) == 0x6E616D65 /* name */ }?.let { b.getInt(it + 8) } ?: return null
        val count = b.getShort(nameOffset + 2).toInt() and 0xFFFF
        val strings = nameOffset + (b.getShort(nameOffset + 4).toInt() and 0xFFFF)
        val found = (0 until count).mapNotNull { i ->
            val r = nameOffset + 6 + i * 12
            val platform = b.getShort(r).toInt() and 0xFFFF
            val nameId = b.getShort(r + 6).toInt() and 0xFFFF
            if (nameId != 1 && nameId != 16 || platform != 1 && platform != 3) return@mapNotNull null
            val len = b.getShort(r + 8).toInt() and 0xFFFF
            val off = strings + (b.getShort(r + 10).toInt() and 0xFFFF)
            val raw = bytes.copyOfRange(off, off + len)
            val s = String(raw, if (platform == 3) Charsets.UTF_16BE else Charsets.ISO_8859_1).trim()
            if (s.isEmpty()) null else Triple(nameId, platform, s)
        }
        found.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }.thenByDescending { it.second }).firstOrNull()?.third
    }.getOrNull()
}
