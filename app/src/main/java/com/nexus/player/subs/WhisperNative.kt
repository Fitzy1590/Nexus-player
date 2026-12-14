package com.nexus.player.subs

/** JNI bridge to the vendored whisper.cpp (arm64-v8a only). [available] is false when the library is missing (e.g. 32-bit device). */
object WhisperNative {
    val available: Boolean = runCatching { System.loadLibrary("nexuswhisper") }.isSuccess

    @JvmStatic external fun nInit(modelPath: String): Long
    @JvmStatic external fun nAbort(handle: Long)
    @JvmStatic external fun nFree(handle: Long)
    /** 16 kHz mono float PCM → "t0ms\u0001t1ms\u0001text" per segment (times relative to the chunk), or null on failure/abort. */
    @JvmStatic external fun nTranscribe(handle: Long, pcm: FloatArray, threads: Int): Array<String>?
}
