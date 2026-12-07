#include <jni.h>
#include "whisper.h"
#include <algorithm>
#include <memory>
#include <string>
#include <thread>
#include <vector>

extern "C" JNIEXPORT jstring JNICALL
Java_com_scribegoblin_stt_SgSttPlugin_transcribePcm(JNIEnv * env, jobject, jstring path, jshortArray pcm) {
    const char * model = env->GetStringUTFChars(path, nullptr);
    if (!model) return nullptr;
    auto params = whisper_context_default_params();
    params.use_gpu = false;
    std::unique_ptr<whisper_context, decltype(&whisper_free)> context(whisper_init_from_file_with_params(model, params), whisper_free);
    env->ReleaseStringUTFChars(path, model);
    if (!context) return nullptr;
    const jsize count = env->GetArrayLength(pcm);
    std::vector<jshort> input(static_cast<size_t>(count));
    env->GetShortArrayRegion(pcm, 0, count, input.data());
    std::vector<float> samples(input.size());
    for (size_t i = 0; i < input.size(); ++i) samples[i] = input[i] / 32768.0f;
    auto decode = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    decode.print_realtime = false;
    decode.print_progress = false;
    decode.print_timestamps = false;
    decode.print_special = false;
    decode.language = "en";
    decode.no_context = true;
    decode.no_timestamps = true;
    decode.single_segment = false;
    decode.n_threads = std::max(1, static_cast<int>(std::thread::hardware_concurrency()) / 2);
    if (whisper_full(context.get(), decode, samples.data(), static_cast<int>(samples.size())) != 0) return nullptr;
    std::string text;
    for (int i = 0; i < whisper_full_n_segments(context.get()); ++i) text += whisper_full_get_segment_text(context.get(), i);
    return env->NewStringUTF(text.c_str());
}
