#include <jni.h>
#include "llama.h"
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

struct Engine {
    llama_model * model = nullptr;
    int threads;
    std::atomic_bool aborted{false};
    double prompt_ms = 0, generation_ms = 0;
    int prompt_tokens = 0, generated_tokens = 0;
};

static bool abort_decode(void * data) {
    return static_cast<Engine *>(data)->aborted.load(std::memory_order_relaxed);
}

static std::string from_java(JNIEnv * env, jstring value) {
    const jchar * chars = env->GetStringChars(value, nullptr);
    if (!chars) return {};
    const jsize length = env->GetStringLength(value);
    std::string result;
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < length && chars[i + 1] >= 0xdc00 && chars[i + 1] <= 0xdfff)
            cp = 0x10000 + ((cp - 0xd800) << 10) + (chars[++i] - 0xdc00);
        if (cp < 0x80) result.push_back(static_cast<char>(cp));
        else if (cp < 0x800) { result.push_back(static_cast<char>(0xc0 | (cp >> 6))); result.push_back(static_cast<char>(0x80 | (cp & 0x3f))); }
        else if (cp < 0x10000) { result.push_back(static_cast<char>(0xe0 | (cp >> 12))); result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f))); result.push_back(static_cast<char>(0x80 | (cp & 0x3f))); }
        else { result.push_back(static_cast<char>(0xf0 | (cp >> 18))); result.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f))); result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f))); result.push_back(static_cast<char>(0x80 | (cp & 0x3f))); }
    }
    env->ReleaseStringChars(value, chars);
    return result;
}

static jstring to_java(JNIEnv * env, const std::string & value) {
    std::vector<jchar> chars;
    for (size_t i = 0; i < value.size();) {
        const uint8_t first = static_cast<uint8_t>(value[i++]);
        uint32_t cp = first;
        int trailing = 0;
        if ((first & 0xe0) == 0xc0) { cp = first & 0x1f; trailing = 1; }
        else if ((first & 0xf0) == 0xe0) { cp = first & 0x0f; trailing = 2; }
        else if ((first & 0xf8) == 0xf0) { cp = first & 0x07; trailing = 3; }
        for (int j = 0; j < trailing && i < value.size(); ++j) cp = (cp << 6) | (static_cast<uint8_t>(value[i++]) & 0x3f);
        if (cp > 0xffff) { cp -= 0x10000; chars.push_back(static_cast<jchar>(0xd800 | (cp >> 10))); chars.push_back(static_cast<jchar>(0xdc00 | (cp & 0x3ff))); }
        else chars.push_back(static_cast<jchar>(cp));
    }
    static const jchar empty = 0;
    return env->NewString(chars.empty() ? &empty : chars.data(), static_cast<jsize>(chars.size()));
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_scribegoblin_llama_SgLlamaPlugin_00024NativeLlama_create(JNIEnv * env, jobject, jstring path, jint threads) {
    static std::once_flag backend;
    std::call_once(backend, llama_backend_init);
    auto engine = std::make_unique<Engine>();
    engine->threads = threads;
    auto params = llama_model_default_params();
    params.n_gpu_layers = 0;
    engine->model = llama_model_load_from_file(from_java(env, path).c_str(), params);
    if (!engine->model) return 0;
    return reinterpret_cast<jlong>(engine.release());
}

extern "C" JNIEXPORT void JNICALL
Java_com_scribegoblin_llama_SgLlamaPlugin_00024NativeLlama_reset(JNIEnv *, jobject, jlong handle) {
    if (handle) reinterpret_cast<Engine *>(handle)->aborted.store(false, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_scribegoblin_llama_SgLlamaPlugin_00024NativeLlama_cancel(JNIEnv *, jobject, jlong handle) {
    if (handle) reinterpret_cast<Engine *>(handle)->aborted.store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_scribegoblin_llama_SgLlamaPlugin_00024NativeLlama_generate(JNIEnv * env, jobject, jlong handle,
        jstring system, jstring prompt, jint max_tokens, jboolean benchmark) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    if (!engine || max_tokens <= 0) return nullptr;
    const std::string input = "<|im_start|>system\n" + from_java(env, system) +
        "<|im_end|>\n<|im_start|>user\n" + from_java(env, prompt) +
        "<|im_end|>\n<|im_start|>assistant\n";
    const auto * vocab = llama_model_get_vocab(engine->model);
    int32_t count = llama_tokenize(vocab, input.data(), static_cast<int32_t>(input.size()), nullptr, 0, true, true);
    if (count >= 0) return nullptr;
    std::vector<llama_token> tokens(static_cast<size_t>(-count));
    if (llama_tokenize(vocab, input.data(), static_cast<int32_t>(input.size()), tokens.data(),
            static_cast<int32_t>(tokens.size()), true, true) < 0 || tokens.empty() || tokens.size() + static_cast<size_t>(max_tokens) > 4096) return nullptr;

    auto context_params = llama_context_default_params();
    context_params.n_ctx = 4096;
    context_params.n_batch = static_cast<uint32_t>(tokens.size());
    context_params.n_threads = engine->threads;
    context_params.n_threads_batch = engine->threads;
    if (benchmark) context_params.no_perf = false;
    context_params.abort_callback = abort_decode;
    context_params.abort_callback_data = engine;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(engine->model, context_params), llama_free);
    if (!ctx) return nullptr;

    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(llama_batch_ext_init(ctx.get()), llama_batch_ext_free);
    if (!batch) return nullptr;
    auto eval = [&](const llama_token * ids, int32_t n, int32_t pos) {
        llama_batch_ext_clear(batch.get());
        for (int32_t i = 0; i < n; ++i) {
            const int32_t index = llama_batch_ext_add_token(batch.get(), 0, ids[i]);
            const llama_pos at = pos + i;
            llama_batch_ext_set_pos(batch.get(), index, &at);
        }
        llama_batch_ext_set_output_logits(batch.get(), n - 1, true);
        return llama_process(ctx.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get());
    };
    if (eval(tokens.data(), static_cast<int32_t>(tokens.size()), 0) != 0) return nullptr;

    auto sampler_params = llama_sampler_chain_default_params();
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(llama_sampler_chain_init(sampler_params), llama_sampler_free);
    if (!sampler) return nullptr;
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
    llama_token im_end = LLAMA_TOKEN_NULL;
    const std::string stop = "<|im_end|>";
    llama_token stop_token;
    if (llama_tokenize(vocab, stop.data(), static_cast<int32_t>(stop.size()), &stop_token, 1, false, true) == 1) im_end = stop_token;

    std::string output;
    for (int32_t i = 0; i < max_tokens && !engine->aborted.load(std::memory_order_relaxed); ++i) {
        const llama_token token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token) || token == im_end) break;
        char piece[256];
        const int32_t bytes = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (bytes < 0) return nullptr;
        output.append(piece, static_cast<size_t>(bytes));
        if (i + 1 < max_tokens && eval(&token, 1, static_cast<int32_t>(tokens.size()) + i) != 0) break;
    }
    if (engine->aborted.load(std::memory_order_relaxed)) return to_java(env, "");
    const auto perf = llama_perf_context(ctx.get());
    engine->prompt_ms = perf.t_p_eval_ms;
    engine->generation_ms = perf.t_eval_ms;
    engine->prompt_tokens = perf.n_p_eval;
    engine->generated_tokens = perf.n_eval;
    return to_java(env, output);
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_scribegoblin_llama_SgLlamaPlugin_00024NativeLlama_metrics(JNIEnv * env, jobject, jlong handle) {
    const auto * engine = reinterpret_cast<Engine *>(handle);
    if (!engine) return nullptr;
    jdouble values[] = {static_cast<double>(engine->prompt_tokens), static_cast<double>(engine->generated_tokens),
        engine->prompt_ms, engine->generation_ms};
    auto result = env->NewDoubleArray(4);
    env->SetDoubleArrayRegion(result, 0, 4, values);
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_scribegoblin_llama_SgLlamaPlugin_00024NativeLlama_close(JNIEnv *, jobject, jlong handle) {
    auto * engine = reinterpret_cast<Engine *>(handle);
    if (!engine) return;
    llama_model_free(engine->model);
    delete engine;
}
