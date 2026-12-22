#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include "whisper.h"

#define LOG_TAG "NotulaWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

// Registry handle hidup. nativeFree hanya melepas entri dari map (tidak
// menunggu whisper_full selesai); shared_ptr menjaga ctx tetap hidup sampai
// inference terakhir selesai, lalu destructor memanggil whisper_free sekali.
struct WhisperHandle {
    whisper_context *ctx = nullptr;
    std::mutex callMutex; // serialisasi transcribe pada handle yang sama
    std::atomic<bool> aborted{false};
    ~WhisperHandle() {
        if (ctx) {
            whisper_free(ctx);
            ctx = nullptr;
        }
    }
};

bool whisperAbortCb(void *user_data) {
    auto *flag = static_cast<std::atomic<bool> *>(user_data);
    return flag && flag->load(std::memory_order_relaxed);
}

std::mutex g_mutex;
std::unordered_map<jlong, std::shared_ptr<WhisperHandle>> g_live;
std::atomic<jlong> g_nextId{1};

// Batas wajar satu panggilan transcribe: 10 menit audio 16 kHz.
// Segmen normal aplikasi <= 20 detik; ini hanya pagar anti-alokasi raksasa.
constexpr jsize kMaxSamples = 16000 * 600;
constexpr size_t kMaxOutputBytes = 1u << 20;

struct JniUtfChars {
    JNIEnv *env = nullptr;
    jstring str = nullptr;
    const char *chars = nullptr;
    ~JniUtfChars() {
        if (env && str && chars) env->ReleaseStringUTFChars(str, chars);
    }
};

std::string jstr(JNIEnv *env, jstring s) {
    if (!env || !s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return "";
    }
    JniUtfChars guard{env, s, c}; // rilis walau konstruksi std::string melempar bad_alloc
    return c ? std::string(c) : std::string();
}

// Hasil dikembalikan sebagai byte UTF-8 mentah (jbyteArray), BUKAN
// NewStringUTF: output Whisper bisa berisi byte UTF-8 tidak valid atau
// karakter 4-byte yang membuat ART abort (Modified UTF-8). Kotlin
// men-decode dengan String(bytes, UTF_8) yang aman (U+FFFD).
jbyteArray toBytes(JNIEnv *env, const std::string &out) {
    if (!env || env->ExceptionCheck()) return nullptr;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(out.size()));
    if (!arr || env->ExceptionCheck()) return nullptr; // OOM / pending exception
    if (!out.empty()) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(out.size()),
                                reinterpret_cast<const jbyte *>(out.data()));
        if (env->ExceptionCheck()) return nullptr;
    }
    return arr;
}

jbyteArray emptyBytes(JNIEnv *env) {
    if (!env || env->ExceptionCheck()) return nullptr;
    return toBytes(env, "");
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_id_notula_app_stt_WhisperLib_nativeInit(
        JNIEnv *env, jobject, jbyteArray modelPathUtf8) {
    try {
        if (!env || !modelPathUtf8) return 0;
        jsize n = env->GetArrayLength(modelPathUtf8);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return 0;
        }
        // Path berkas bisa berisi karakter 4-byte (emoji di nama folder):
        // terima UTF-8 standar dari Kotlin, bukan Modified UTF-8 JNI.
        if (n <= 0 || n > 8192) return 0;
        std::vector<jbyte> buf(static_cast<size_t>(n));
        env->GetByteArrayRegion(modelPathUtf8, 0, n, buf.data());
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return 0;
        }
        std::string path(reinterpret_cast<const char *>(buf.data()), static_cast<size_t>(n));
        if (path.empty() ||
            path.find('\0') != std::string::npos) {
            return 0;
        }
        whisper_context_params cp = whisper_context_default_params();
        cp.use_gpu = false;
        cp.flash_attn = false;
        whisper_context *ctx = whisper_init_from_file_with_params(path.c_str(), cp);
        if (!ctx) {
            LOGI("failed to load whisper model");
            return 0;
        }
        try {
            auto handle = std::make_shared<WhisperHandle>();
            handle->ctx = ctx;
            ctx = nullptr; // kepemilikan pindah ke handle (RAII)
            jlong id;
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                id = g_nextId.fetch_add(1);
                g_live.emplace(id, handle);
            }
            return id;
        } catch (...) {
            // Bila make_shared/emplace gagal (bad_alloc), handle yang sudah
            // jadi membebaskan ctx lewat destructor; ctx mentah hanya perlu
            // dibebaskan jika make_shared belum mengambil alih.
            if (ctx) whisper_free(ctx);
            return 0;
        }
    } catch (...) {
        // bad_alloc dsb. tidak boleh menembus batas JNI (std::terminate).
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_id_notula_app_stt_WhisperLib_nativeTranscribe(
        JNIEnv *env, jobject, jlong ptr, jfloatArray samples, jint threads, jstring language) {
    try {
        if (!env || !ptr || !samples) return nullptr;
        jsize n = env->GetArrayLength(samples);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return nullptr;
        }
        if (n <= 0 || n > kMaxSamples) return nullptr;

        // Cek hidup/abort SEBELUM alokasi PCM besar (hingga ~38 MB).
        {
            std::lock_guard<std::mutex> lock(g_mutex);
            auto it = g_live.find(ptr);
            if (it == g_live.end()) return nullptr;
            if (it->second->aborted.load(std::memory_order_relaxed)) {
                return emptyBytes(env);
            }
        }

        std::vector<float> pcm(static_cast<size_t>(n));
        env->GetFloatArrayRegion(samples, 0, n, pcm.data());
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return nullptr;
        }

        std::string lang = jstr(env, language);
        // Kode tak dikenal jangan membuat decoder gagal total: auto-detect.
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

        // Ambil shared_ptr hanya sebentar; nativeFree tidak menunggu
        // whisper_full. Handle tetap hidup sampai transcribe ini selesai.
        std::shared_ptr<WhisperHandle> handle;
        {
            std::lock_guard<std::mutex> lock(g_mutex);
            auto it = g_live.find(ptr);
            if (it == g_live.end()) return nullptr;
            handle = it->second;
        }
        std::string out;
        {
            std::lock_guard<std::mutex> callLock(handle->callMutex);
            whisper_context *ctx = handle->ctx;
            if (!ctx) return nullptr;
            // nativeFree() mengeset flag ini agar whisper_full berhenti cepat
            // dan memori model bisa dibebaskan saat ganti model/sesi.
            if (handle->aborted.load(std::memory_order_relaxed)) return emptyBytes(env);
            params.abort_callback = whisperAbortCb;
            params.abort_callback_user_data = &handle->aborted;
            auto t0 = std::chrono::steady_clock::now();
            LOGI("whisper_full start: samples=%d threads=%d lang=%s", (int) pcm.size(),
                 params.n_threads, params.language ? params.language : "(null)");
            int rc = whisper_full(ctx, params, pcm.data(), (int) pcm.size());
            long long ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now() - t0).count();
            LOGI("whisper_full done: rc=%d in %lld ms", rc, ms);
            if (rc != 0) {
                LOGI("whisper_full failed (aborted=%d)",
                     handle->aborted.load(std::memory_order_relaxed) ? 1 : 0);
                // Abort yang disengaja = hentikan bersih tanpa error; kegagalan
                // native lain harus null agar Kotlin melempar IOException.
                if (handle->aborted.load(std::memory_order_relaxed)) return emptyBytes(env);
                return nullptr;
            }
            int segments = whisper_full_n_segments(ctx);
            if (segments < 0) segments = 0;
            if (segments > 10000) segments = 10000;
            for (int i = 0; i < segments; ++i) {
                if (out.size() >= kMaxOutputBytes) break;
                const char *text = whisper_full_get_segment_text(ctx, i);
                if (text) {
                    size_t remain = kMaxOutputBytes - out.size();
                    size_t len = std::char_traits<char>::length(text);
                    if (len <= remain) {
                        out.append(text, len);
                    } else {
                        // Jangan potong di tengah urutan UTF-8 multi-byte.
                        size_t cut = remain;
                        while (cut > 0 &&
                               (static_cast<unsigned char>(text[cut]) & 0xC0) == 0x80) {
                            --cut;
                        }
                        out.append(text, cut);
                        break;
                    }
                }
            }
        }
        // trim leading/trailing spaces
        size_t a = out.find_first_not_of(" \t\n");
        size_t b = out.find_last_not_of(" \t\n");
        out = (a == std::string::npos) ? "" : out.substr(a, b - a + 1);
        return toBytes(env, out);
    } catch (...) {
        // Jangan panggil JNI yang melanggar aturan bila masih ada exception
        // Java pending; kegagalan tak terduga dikembalikan null (bukan
        // transkrip kosong palsu) agar pemanggil tahu inferensi gagal.
        if (!env || env->ExceptionCheck()) return nullptr;
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_id_notula_app_stt_WhisperLib_nativeAbort(JNIEnv *, jobject, jlong ptr) {
    try {
        if (!ptr) return;
        std::lock_guard<std::mutex> lock(g_mutex);
        auto it = g_live.find(ptr);
        if (it != g_live.end()) {
            // Set flag agar whisper_full yang sedang berjalan berhenti cepat
            // tanpa melepas handle (nativeFree tetap pemilik pelepasan).
            it->second->aborted.store(true, std::memory_order_relaxed);
        }
    } catch (...) {
        // Jangan biarkan exception C++ menembus JNI.
    }
}

extern "C" JNIEXPORT void JNICALL
Java_id_notula_app_stt_WhisperLib_nativeFree(JNIEnv *, jobject, jlong ptr) {
    try {
        if (!ptr) return;
        std::shared_ptr<WhisperHandle> handle;
        {
            std::lock_guard<std::mutex> lock(g_mutex);
            auto it = g_live.find(ptr);
            if (it == g_live.end()) return;
            // Minta whisper_full yang sedang berjalan berhenti di kesempatan pertama.
            it->second->aborted.store(true, std::memory_order_relaxed);
            handle = it->second;
            g_live.erase(it);
        }
        // handle lokal dilepas di sini; jika transcribe masih memegang
        // shared_ptr, whisper_free terjadi di thread transcribe setelah selesai
        // tanpa memblokir nativeFree. Free ganda diabaikan karena entri hilang.
    } catch (...) {
        // Jangan biarkan exception C++ menembus JNI.
    }
}
