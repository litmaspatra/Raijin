// VO-2: thin JNI bridge to whisper.cpp. Audio and text stay in this process.
#include <jni.h>
#include <mutex>
#include <string>
#include "whisper.h"

namespace {
std::mutex g_whisper_mutex;

// Convert standard UTF-8 bytes to Java String safely.
// Avoids JNI NewStringUTF aborts on 4-byte UTF-8 or malformed byte sequences.
jstring utf8ToJString(JNIEnv *env, const std::string &utf8) {
    if (utf8.empty()) {
        return env->NewStringUTF("");
    }
    const auto len = static_cast<jsize>(utf8.size());
    jbyteArray bytes = env->NewByteArray(len);
    if (bytes == nullptr) {
        return env->NewStringUTF("");
    }
    env->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte *>(utf8.data()));
    jclass stringClass = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(stringClass, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = static_cast<jstring>(env->NewObject(stringClass, ctor, bytes, charset));
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(stringClass);
    env->DeleteLocalRef(bytes);
    return result != nullptr ? result : env->NewStringUTF("");
}
} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_raijin_app_audio_WhisperNative_nativeInit(JNIEnv *env, jclass, jstring modelPath) {
    if (modelPath == nullptr) return 0;
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    if (path == nullptr) return 0;
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cp);
    env->ReleaseStringUTFChars(modelPath, path);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_raijin_app_audio_WhisperNative_nativeFree(JNIEnv *, jclass, jlong handle) {
    if (handle == 0) return;
    std::lock_guard<std::mutex> lock(g_whisper_mutex);
    whisper_free(reinterpret_cast<whisper_context *>(handle));
}

JNIEXPORT jstring JNICALL
Java_com_raijin_app_audio_WhisperNative_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray samples, jstring language, jint threads) {
    if (handle == 0 || samples == nullptr || language == nullptr) {
        return env->NewStringUTF("");
    }
    jsize n = env->GetArrayLength(samples);
    if (n <= 0) {
        return env->NewStringUTF("");
    }

    const char *lang = env->GetStringUTFChars(language, nullptr);
    if (lang == nullptr) {
        return env->NewStringUTF("");
    }
    std::string langStr(lang);
    env->ReleaseStringUTFChars(language, lang);

    jfloat *data = env->GetFloatArrayElements(samples, nullptr);
    if (data == nullptr) {
        return env->NewStringUTF("");
    }

    std::string out;
    {
        std::lock_guard<std::mutex> lock(g_whisper_mutex);
        auto *ctx = reinterpret_cast<whisper_context *>(handle);
        whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        p.print_realtime = false;
        p.print_progress = false;
        p.print_timestamps = false;
        p.print_special = false;
        p.translate = false;
        p.no_context = true;
        p.single_segment = false;
        p.no_timestamps = true;
        p.suppress_blank = true;
        p.n_threads = threads > 0 ? threads : 1;
        p.language = (langStr.empty() || langStr == "auto") ? "auto" : langStr.c_str();

        int rc = whisper_full(ctx, p, data, n);
        if (rc == 0) {
            int segs = whisper_full_n_segments(ctx);
            for (int i = 0; i < segs; i++) {
                const char *seg = whisper_full_get_segment_text(ctx, i);
                if (seg != nullptr) out += seg;
            }
        }
    }

    env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);
    return utf8ToJString(env, out);
}

}
