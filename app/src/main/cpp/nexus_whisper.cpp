// JNI bridge: one whisper context, 16 kHz mono float PCM in, "t0\u0001t1\u0001text" segment strings out.
#include <jni.h>
#include <atomic>
#include <string>
#include <vector>
#include "whisper.h"

namespace {
struct Handle {
    whisper_context* ctx = nullptr;
    std::atomic<bool> abort{false};
};
}

extern "C" {

JNIEXPORT jlong JNICALL Java_com_nexus_player_subs_WhisperNative_nInit(JNIEnv* env, jclass, jstring path) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context* ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    if (!ctx) return 0;
    Handle* h = new Handle();
    h->ctx = ctx;
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL Java_com_nexus_player_subs_WhisperNative_nAbort(JNIEnv*, jclass, jlong handle) {
    if (handle) reinterpret_cast<Handle*>(handle)->abort.store(true);
}

JNIEXPORT void JNICALL Java_com_nexus_player_subs_WhisperNative_nFree(JNIEnv*, jclass, jlong handle) {
    if (!handle) return;
    Handle* h = reinterpret_cast<Handle*>(handle);
    whisper_free(h->ctx);
    delete h;
}

// Returns null on failure/abort, otherwise an array of "t0ms\u0001t1ms\u0001text".
JNIEXPORT jobjectArray JNICALL Java_com_nexus_player_subs_WhisperNative_nTranscribe(
        JNIEnv* env, jclass, jlong handle, jfloatArray pcm, jint threads) {
    if (!handle) return nullptr;
    Handle* h = reinterpret_cast<Handle*>(handle);
    h->abort.store(false);
    jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.n_threads = threads;
    wp.language = "en";
    wp.translate = false;
    wp.no_context = true;
    wp.print_special = false;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_timestamps = false;
    wp.suppress_blank = true;
    wp.suppress_nst = true;
    wp.temperature_inc = 0.0f;   // no re-decode fallbacks: bounded time per chunk
    wp.no_speech_thold = 0.6f;
    wp.abort_callback = [](void* user) { return static_cast<Handle*>(user)->abort.load(); };
    wp.abort_callback_user_data = h;

    if (whisper_full(h->ctx, wp, samples.data(), n) != 0 || h->abort.load()) return nullptr;

    int segs = whisper_full_n_segments(h->ctx);
    jclass str = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(segs, str, nullptr);
    for (int i = 0; i < segs; i++) {
        std::string line = std::to_string(whisper_full_get_segment_t0(h->ctx, i) * 10) + "\x01" +
                           std::to_string(whisper_full_get_segment_t1(h->ctx, i) * 10) + "\x01" +
                           whisper_full_get_segment_text(h->ctx, i);
        env->SetObjectArrayElement(out, i, env->NewStringUTF(line.c_str()));
    }
    return out;
}

}  // extern "C"
