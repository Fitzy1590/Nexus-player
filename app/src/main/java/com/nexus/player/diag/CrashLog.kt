package com.nexus.player.diag

import android.content.Context
import java.io.File

/** Always-on, zero steady-state cost: only runs when the app dies. Keeps the last redacted stack trace on disk. */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { file(app).writeText(Redactor.redact("thread=${t.name}\n${e.stackTraceToString()}")) }
            previous?.uncaughtException(t, e)
        }
    }

    fun read(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()
    fun clear(ctx: Context) { file(ctx).delete() }
}
