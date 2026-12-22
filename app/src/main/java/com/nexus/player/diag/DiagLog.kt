package com.nexus.player.diag

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Toggle-controlled ring buffer. When [enabled] is false, [log] is a single field read. */
object DiagLog {
    @Volatile var enabled = false
        set(v) { field = v; if (!v) synchronized(lines) { lines.clear() } }

    private const val MAX = 2000
    private val lines = ArrayDeque<String>(MAX)
    private val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun log(tag: String, msg: () -> String) {
        if (!enabled) return
        val text = "[$tag] ${Redactor.redact(msg())}"
        synchronized(lines) { // SimpleDateFormat is not thread-safe and callers log from several threads
            if (lines.size == MAX) lines.removeFirst(); lines.addLast("${ts.format(Date())} $text")
        }
    }

    /** Writes one sanitised .txt and returns a share intent. [state] is redacted again on export. */
    fun export(ctx: Context, state: String): Intent {
        val dir = File(ctx.cacheDir, "diag").apply { mkdirs() }
        val f = File(dir, "nexus-diag-${System.currentTimeMillis()}.txt")
        val body = body(ctx, state)
        f.writeText(body)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.diag", f)
        return Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Saves the sanitised package to Downloads (API 29+) or app external files; returns a display path. */
    fun saveLocal(ctx: Context, state: String): String {
        val name = "nexus-diag-${System.currentTimeMillis()}.txt"
        val body = body(ctx, state)
        if (Build.VERSION.SDK_INT >= 29) {
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/NexusPlayer")
            }
            val uri = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: error("insert failed")
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(body.toByteArray()) }
            return "Download/NexusPlayer/$name"
        }
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        File(dir, name).writeText(body)
        return "${dir.absolutePath}/$name"
    }

    /** The sanitised package text shared by export and GitHub upload. */
    fun body(ctx: Context, state: String): String {
        return buildString {
            appendLine("# Nexus Player diagnostic package")
            appendLine("app=${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
            appendLine("logging=${if (enabled) "on" else "off"}")
            appendLine("\n## State"); appendLine(Redactor.redact(state))
            appendLine("\n## Log"); synchronized(lines) { lines.forEach(::appendLine) }
        }
    }
}
