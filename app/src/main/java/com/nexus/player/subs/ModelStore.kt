package com.nexus.player.subs

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** English-only whisper.cpp models, downloaded once on first use. SHA-1 values are from whisper.cpp models/README.md (v1.9.6). */
enum class AiModel(val file: String, val sha1: String, val bytes: Long, val label: String) {
    TINY("ggml-tiny.en.bin", "c78c86eb1a8faa21b369bcd33207cc90d64ae9df", 75L shl 20, "Tiny (fastest)"),
    BASE("ggml-base.en.bin", "137c40403d78fd54d454da0f9bd998f78703390c", 142L shl 20, "Base (better)");

    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"
    val sizeLabel: String get() = "${bytes shr 20} MB"
}

object ModelStore {
    fun dir(filesDir: File) = File(filesDir, "ai_models")
    fun fileFor(filesDir: File, m: AiModel) = File(dir(filesDir), m.file)

    fun sha1Hex(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-1")
        val buf = ByteArray(1 shl 16)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Complete, untampered model: sha-1 equals the pinned value. */
    fun isValid(f: File, m: AiModel): Boolean = f.isFile && f.length() > 1_000_000 && f.inputStream().use { sha1Hex(it) } == m.sha1
}
