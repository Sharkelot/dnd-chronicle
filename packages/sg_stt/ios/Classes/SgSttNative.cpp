#include "whisper.h"
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

extern "C" const char *sg_whisper_version() { return whisper_version(); }
extern "C" bool sg_whisper_symbol_available() { return &whisper_init_from_file_with_params != nullptr; }
extern "C" char *sg_whisper_transcribe(const char *path, const int16_t *pcm, size_t count) {
  auto params = whisper_context_default_params();
  params.use_gpu = false;
  std::unique_ptr<whisper_context, decltype(&whisper_free)> ctx(
      whisper_init_from_file_with_params(path, params), whisper_free);
  if (!ctx || count > static_cast<size_t>(INT32_MAX)) return nullptr;
  std::vector<float> samples(count);
  for (size_t i = 0; i < count; ++i) samples[i] = pcm[i] / 32768.0f;
  auto decode = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
  decode.print_realtime = decode.print_progress = decode.print_timestamps = decode.print_special = false;
  decode.language = "en";
  decode.no_context = decode.no_timestamps = true;
  if (whisper_full(ctx.get(), decode, samples.data(), static_cast<int>(samples.size())) != 0) return nullptr;
  std::string text;
  for (int i = 0; i < whisper_full_n_segments(ctx.get()); ++i) text += whisper_full_get_segment_text(ctx.get(), i);
  return strdup(text.c_str());
}
extern "C" void sg_whisper_free_text(char *text) { free(text); }
