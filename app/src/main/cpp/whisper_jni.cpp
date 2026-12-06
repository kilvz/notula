#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <cstdio>
#include <chrono>
#include "whisper.h"

#define LOG_TAG "NotulaWhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static std::string jstr(JNIEnv *env, jstring s) {
    if (!s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jlong JNICALL
Java_id_notula_app_stt_WhisperLib_nativeInit(JNIEnv *env, jobject, jstring modelPath) {
    std::string path = jstr(env, modelPath);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path.c_str(), cp);
    if (!ctx) {
        LOGI("failed to load model: %s", path.c_str());
        return 0;
    }
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jstring JNICALL
Java_id_notula_app_stt_WhisperLib_nativeTranscribe(
        JNIEnv *env, jobject, jlong ptr, jfloatArray samples, jint threads, jstring language) {
    auto *ctx = reinterpret_cast<whisper_context *>(ptr);
    if (!ctx) return env->NewStringUTF("");

    jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm((size_t) n);
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime   = false;
    params.print_progress   = false;
    params.print_timestamps = false;
    params.print_special    = false;
    params.translate        = false;
    params.n_threads        = threads > 0 ? threads : 4;
    params.no_context       = true;
    params.single_segment   = false;
    params.suppress_blank   = true;
    params.temperature      = 0.0f;
    params.max_len          = 0;
    params.token_timestamps = false;

    std::string lang = jstr(env, language);
    // Kode tak dikenal (mis. "su"/"jv" di versi whisper lama) jangan sampai
    // membuat decoder gagal total: kembali ke auto-detect.
    if (lang.empty() || (lang != "auto" && whisper_lang_id(lang.c_str()) == -1)) {
        lang = "auto";
    }
    params.language = lang.c_str();

    auto t0 = std::chrono::steady_clock::now();
    LOGI("whisper_full start: samples=%d threads=%d lang=%s", (int) pcm.size(), params.n_threads,
         params.language ? params.language : "(null)");
    int rc = whisper_full(ctx, params, pcm.data(), (int) pcm.size());
    long long ms = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - t0).count();
    LOGI("whisper_full done: rc=%d in %lld ms", rc, ms);

    if (rc != 0) {
        LOGI("whisper_full failed");
        return env->NewStringUTF("");
    }

    std::string out;
    int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; ++i) {
        const char *text = whisper_full_get_segment_text(ctx, i);
        if (text) out += text;
    }
    // trim leading/trailing spaces
    size_t a = out.find_first_not_of(" \t\n");
    size_t b = out.find_last_not_of(" \t\n");
    out = (a == std::string::npos) ? "" : out.substr(a, b - a + 1);

    return env->NewStringUTF(out.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_id_notula_app_stt_WhisperLib_nativeFree(JNIEnv *, jobject, jlong ptr) {
    if (ptr) whisper_free(reinterpret_cast<whisper_context *>(ptr));
}
