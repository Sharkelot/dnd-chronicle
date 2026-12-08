#include "llama.h"
#include <atomic>
#include <climits>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

struct Engine { llama_model *model = nullptr; int threads = 2; std::atomic_bool aborted{false}; };
static bool abort_decode(void *data) { return static_cast<Engine *>(data)->aborted.load(std::memory_order_relaxed); }
static std::once_flag backend;
extern "C" const char *sg_llama_version() { return llama_version(); }
extern "C" bool sg_llama_symbol_available() {
  std::call_once(backend, llama_backend_init);
  const char *version = llama_version();
  auto params = llama_model_default_params();
  return version != nullptr && version[0] != '\0' && params.n_gpu_layers >= -1;
}
extern "C" void *sg_llama_create(const char *path, int threads) {
  std::call_once(backend, llama_backend_init);
  auto engine = std::make_unique<Engine>(); engine->threads = threads;
  auto params = llama_model_default_params(); params.n_gpu_layers = 0;
  engine->model = llama_model_load_from_file(path, params);
  return engine->model ? engine.release() : nullptr;
}
extern "C" void sg_llama_reset(void *handle) { if (handle) static_cast<Engine *>(handle)->aborted.store(false, std::memory_order_relaxed); }
extern "C" void sg_llama_cancel(void *handle) { if (handle) static_cast<Engine *>(handle)->aborted.store(true, std::memory_order_relaxed); }
extern "C" char *sg_llama_generate(void *handle, const char *system, const char *prompt, int max_tokens) {
  auto *engine = static_cast<Engine *>(handle);
  if (!engine || max_tokens <= 0) return nullptr;
  const std::string input = std::string("<|im_start|>system\n") + system + "<|im_end|>\n<|im_start|>user\n" + prompt + "<|im_end|>\n<|im_start|>assistant\n";
  const auto *vocab = llama_model_get_vocab(engine->model);
  int32_t count = llama_tokenize(vocab, input.data(), static_cast<int32_t>(input.size()), nullptr, 0, true, true);
  if (count >= 0) return nullptr;
  std::vector<llama_token> tokens(static_cast<size_t>(-count));
  if (llama_tokenize(vocab, input.data(), static_cast<int32_t>(input.size()), tokens.data(), static_cast<int32_t>(tokens.size()), true, true) < 0 || tokens.empty() || tokens.size() + static_cast<size_t>(max_tokens) > 4096) return nullptr;
  auto cp = llama_context_default_params(); cp.n_ctx = 4096; cp.n_batch = static_cast<uint32_t>(tokens.size()); cp.n_threads = engine->threads; cp.n_threads_batch = engine->threads; cp.abort_callback = abort_decode; cp.abort_callback_data = engine;
  std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(engine->model, cp), llama_free);
  if (!ctx) return nullptr;
  std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(llama_batch_ext_init(ctx.get()), llama_batch_ext_free);
  if (!batch) return nullptr;
  auto eval = [&](const llama_token *ids, int32_t n, int32_t pos) {
    llama_batch_ext_clear(batch.get());
    for (int32_t i = 0; i < n; ++i) { const int32_t index = llama_batch_ext_add_token(batch.get(), 0, ids[i]); const llama_pos at = pos + i; llama_batch_ext_set_pos(batch.get(), index, &at); }
    llama_batch_ext_set_output_logits(batch.get(), n - 1, true);
    return llama_process(ctx.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get());
  };
  if (eval(tokens.data(), static_cast<int32_t>(tokens.size()), 0) != 0) return nullptr;
  auto sp = llama_sampler_chain_default_params();
  std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(llama_sampler_chain_init(sp), llama_sampler_free);
  if (!sampler) return nullptr;
  llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
  llama_token end = LLAMA_TOKEN_NULL; const std::string stop = "<|im_end|>";
  if (llama_tokenize(vocab, stop.data(), static_cast<int32_t>(stop.size()), &end, 1, false, true) != 1) end = LLAMA_TOKEN_NULL;
  std::string output;
  for (int i = 0; i < max_tokens && !engine->aborted.load(std::memory_order_relaxed); ++i) {
    const llama_token token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
    if (llama_vocab_is_eog(vocab, token) || token == end) break;
    char piece[256]; const int32_t bytes = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
    if (bytes < 0) return nullptr;
    output.append(piece, static_cast<size_t>(bytes));
    if (i + 1 < max_tokens && eval(&token, 1, static_cast<int32_t>(tokens.size()) + i) != 0) break;
  }
  if (engine->aborted.load(std::memory_order_relaxed)) output.clear();
  return strdup(output.c_str());
}
extern "C" void sg_llama_free_text(char *text) { free(text); }
extern "C" void sg_llama_close(void *handle) { auto *engine = static_cast<Engine *>(handle); if (engine) { llama_model_free(engine->model); delete engine; } }
