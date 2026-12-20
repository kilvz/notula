#include <jni.h>
#include <android/log.h>
#include <chrono>
#include <cstdint>
#include <mutex>
#include <string>
#include <unordered_set>
#include <vector>
#include "whisper.h"

#define LOG_TAG "NotulaWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

// Registry handle hidup + mutex global: nativeTranscribe memegang mutex
// selama whisper_full berjalan dan nativeFree mengambil mutex yang sama,
// jadi free tidak pernah berjalan bersamaan dengan transcribe (use-after-
// free) dan ptr yang sudah dibebaskan / tidak dikenal tidak di-free dua kali.
std::mutex g_mutex;
std::unordered_set<whisper_context *> g_live;

// Batas wajar satu panggilan transcribe: 10 menit audio 16 kHz.
// Segmen normal aplikasi <= 20 detik; ini hanya pagar anti-alokasi raksasa.
constexpr jsize kMaxSamples = 16000 * 600;
constexpr size_t kMaxOutputBytes = 1u << 20;

std::string jstr(JNIEnv *env, jstring s) {
    if (!env || !s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return "";
    }
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// Hasil dikembalikan sebagai byte UTF-8 mentah (jbyteArray), BUKAN
// NewStringUTF: output Whisper bisa berisi byte UTF-8 tidak valid atau
// karakter 4-byte yang membuat ART abort (Modified UTF-8). Kotlin
// men-decode dengan String(bytes, UTF_8) yang aman (U+FFFD).
jbyteArray toBytes(JNIEnv *env, const std::string &out) {
    if (!env) return nullptr;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(out.size()));
    if (!arr || env->ExceptionCheck()) return nullptr; // OOM: biarkan exception Java naik
    if (!out.empty()) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(out.size()),
                                reinterpret_cast<const jbyte *>(out.data()));
        if (env->ExceptionCheck()) return nullptr;
    }
    return arr;
}

jbyteArray emptyBytes(JNIEnv *env) { return toBytes(env, ""); }

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_id_notula_app_stt_WhisperLib_nativeInit(JNIEnv *env, jobject, jstring modelPath) {
    try {
        if (!env || !modelPath) return 0;
        std::string path = jstr(env, modelPath);
        if (path.empty()) return 0;
        whisper_context_params cp = whisper_context_default_params();
        cp.use_gpu = false;
        cp.flash_attn = false;
        whisper_context *ctx = whisper_init_from_file_with_params(path.c_str(), cp);
        if (!ctx) {
            LOGI("failed to load model: %s", path.c_str());
            return 0;
        }
        std::lock_guard<std::mutex> lock(g_mutex);
        g_live.insert(ctx);
        return reinterpret_cast<jlong>(ctx);
    } catch (...) {
        // bad_alloc dsb. tidak boleh menembus batas JNI (std::terminate).
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_id_notula_app_stt_WhisperLib_nativeTranscribe(
        JNIEnv *env, jobject, jlong ptr, jfloatArray samples, jint threads, jstring language) {
    try {
        if (!env || !ptr || !samples) return emptyBytes(env);
        jsize n = env->GetArrayLength(samples);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return emptyBytes(env);
        }
        if (n <= 0 || n > kMaxSamples) return emptyBytes(env);

        std::vector<float> pcm(static_cast<size_t>(n));
        env->GetFloatArrayRegion(samples, 0, n, pcm.data());
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return emptyBytes(env);
        }

        std::string lang = jstr(env, language);
        // Kode tak dikenal (mis. "su"/"jv" di versi whisper lama) jangan sampai
        // membuat decoder gagal total: kembali ke auto-detect.
        if (lang.empty() || (lang != "auto" && whisper_lang_id(lang.c_str()) == -1)) {
            lang = "auto";
        }

        whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.print_realtime   = false;
        params.print_progress   = false;
        params.print_timestamps = false;
        params.print_special    = false;
        params.translate        = false;
        params.n_threads        = threads > 0 ? (threads > 8 ? 8 : threads) : 4;
        params.no_context       = true;
        params.single_segment   = false;
        params.suppress_blank   = true;
        params.temperature      = 0.0f;
        params.max_len          = 0;
        params.token_timestamps = false;
        params.language         = lang.c_str();

        std::string out;
        {
            // Pegang mutex selama ctx dipakai: nativeFree menunggu di sini,
            // dan ptr yang sudah tidak terdaftar (sudah di-free) ditolak.
            std::lock_guard<std::mutex> lock(g_mutex);
            auto *ctx = reinterpret_cast<whisper_context *>(ptr);
            if (g_live.find(ctx) == g_live.end()) return emptyBytes(env);

            auto t0 = std::chrono::steady_clock::now();
            LOGI("whisper_full start: samples=%d threads=%d lang=%s", (int) pcm.size(),
                 params.n_threads, params.language ? params.language : "(null)");
            int rc = whisper_full(ctx, params, pcm.data(), (int) pcm.size());
            long long ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now() - t0).count();
            LOGI("whisper_full done: rc=%d in %lld ms", rc, ms);
            if (rc != 0) {
                LOGI("whisper_full failed");
                return emptyBytes(env);
            }
            int segments = whisper_full_n_segments(ctx);
            if (segments < 0) segments = 0;
            if (segments > 10000) segments = 10000;
            for (int i = 0; i < segments; ++i) {
                const char *text = whisper_full_get_segment_text(ctx, i);
                if (text) out += text;
                if (out.size() > kMaxOutputBytes) break;
            }
        }
        // trim leading/trailing spaces
        size_t a = out.find_first_not_of(" \t\n");
        size_t b = out.find_last_not_of(" \t\n");
        out = (a == std::string::npos) ? "" : out.substr(a, b - a + 1);
        return toBytes(env, out);
    } catch (...) {
        return emptyBytes(env);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_id_notula_app_stt_WhisperLib_nativeFree(JNIEnv *, jobject, jlong ptr) {
    try {
        if (!ptr) return;
        std::lock_guard<std::mutex> lock(g_mutex);
        auto *ctx = reinterpret_cast<whisper_context *>(ptr);
        // Hapus dari registry sebelum free; ptr tak dikenal / double-free diabaikan.
        if (g_live.erase(ctx) == 0) return;
        whisper_free(ctx);
    } catch (...) {
        // Jangan biarkan exception C++ menembus JNI.
    }
}
