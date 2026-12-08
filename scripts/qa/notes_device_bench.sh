#!/usr/bin/env bash
# Usage: scripts/qa/notes_device_bench.sh [-s ANDROID_SERIAL] [0.5|1.5|4]
# For x86_64 AVD smoke only, set ANDROID_TARGET_PLATFORM=android-x64.
# Downloads and verifies a pinned GGUF on the host, then runs the real Flutter notes pipeline via sg_llama JNI.
set -euo pipefail
cd "$(dirname "$0")/../.."
ROOT="$PWD"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="${ADB:-$SDK/platform-tools/adb}"
FLUTTER="${FLUTTER_BIN:-$HOME/sdk/flutter/bin/flutter}"
TARGET_PLATFORM="${ANDROID_TARGET_PLATFORM:-android-arm64}"
CACHE="${QA_CACHE_DIR:-$HOME/.cache/scribe-flutter-qa/models}"
RUN="build/notes-device-bench/$(date -u +%Y%m%d-%H%M%S)"
SERIAL="${ANDROID_SERIAL:-}"
while getopts ':s:' opt; do case "$opt" in s) SERIAL="$OPTARG";; *) exit 2;; esac; done
shift $((OPTIND - 1))
MODEL="${1:-1.5}"
case "$MODEL" in
  0.5)
    NAME=qwen2.5-0.5b-instruct-q4_k_m.gguf
    URL='https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf'
    SHA=74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db ;;
  1.5)
    NAME=qwen2.5-1.5b-instruct-q4_k_m.gguf
    URL='https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf'
    SHA=6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e ;;
  4)
    NAME=Qwen3-4B-Q4_K_M.gguf
    URL='https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/bc640142c66e1fdd12af0bd68f40445458f3869b/Qwen3-4B-Q4_K_M.gguf'
    SHA=7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5 ;;
  *) echo 'Model must be 0.5, 1.5, or 4' >&2; exit 2;;
esac
mkdir -p "$CACHE" "$RUN"
GGUF="$CACHE/$NAME"
if [[ ! -s "$GGUF" ]] || [[ "$(sha256sum "$GGUF" | cut -d' ' -f1)" != "$SHA" ]]; then
  rm -f "$GGUF"
  curl --fail --location --retry 3 "$URL" -o "$GGUF"
fi
echo "$SHA  $GGUF" | sha256sum --check
if [[ -z "$SERIAL" ]]; then
  mapfile -t DEVICES < <("$ADB" devices | awk '$2 == "device" && $1 !~ /^emulator-/ {print $1}')
  [[ ${#DEVICES[@]} -eq 1 ]] || { echo 'Connect one Android phone or pass -s SERIAL' >&2; exit 2; }
  SERIAL="${DEVICES[0]}"
fi
"$ADB" -s "$SERIAL" get-state >/dev/null
cp scripts/qa/notes_device_bench_driver.dart app/integration_test/notes_device_bench.dart
cleanup() { rm -f app/integration_test/notes_device_bench.dart; }
trap cleanup EXIT
(
  cd app
  "$FLUTTER" build apk --debug --target-platform "$TARGET_PLATFORM" >"$ROOT/$RUN/build.log" 2>&1
)
"$ADB" -s "$SERIAL" install -r app/build/app/outputs/flutter-apk/app-debug.apk >>"$RUN/build.log"
"$ADB" -s "$SERIAL" shell run-as com.scribegoblin.flutter mkdir -p files/bench
"$ADB" -s "$SERIAL" push "$GGUF" /data/local/tmp/sg-bench-model.gguf >/dev/null
"$ADB" -s "$SERIAL" push scripts/qa/fixtures/notes-bench-transcript.txt /data/local/tmp/sg-bench-transcript.txt >/dev/null
printf '%s' "$NAME" >"$RUN/model-name.txt"
"$ADB" -s "$SERIAL" push "$RUN/model-name.txt" /data/local/tmp/sg-bench-model-name.txt >/dev/null
"$ADB" -s "$SERIAL" shell run-as com.scribegoblin.flutter cp /data/local/tmp/sg-bench-model.gguf "files/bench/$NAME"
"$ADB" -s "$SERIAL" shell run-as com.scribegoblin.flutter cp /data/local/tmp/sg-bench-model-name.txt files/bench/model-name.txt
"$ADB" -s "$SERIAL" shell run-as com.scribegoblin.flutter cp /data/local/tmp/sg-bench-transcript.txt files/bench/transcript.txt
"$ADB" -s "$SERIAL" shell rm -f /data/local/tmp/sg-bench-model.gguf /data/local/tmp/sg-bench-transcript.txt /data/local/tmp/sg-bench-model-name.txt
(
  cd app
  timeout 3h "$FLUTTER" drive --driver=test_driver/integration_test.dart --target=integration_test/notes_device_bench.dart -d "$SERIAL" --keep-app-running
) >"$RUN/flutter.log" 2>&1 || { cat "$RUN/flutter.log"; exit 1; }
"$ADB" -s "$SERIAL" exec-out run-as com.scribegoblin.flutter cat files/bench/results.json >"$RUN/results.json"
python3 - "$RUN/results.json" <<'PY'
import json, sys
r = json.load(open(sys.argv[1]))
print(f"JSON results: {sys.argv[1]}")
print(f"Model: {r['model']}; total wall: {r['total_wall_ms']/1000:.1f}s; peak RSS: {r['peak_rss_kb']/1024:.1f} MiB")
for i, s in enumerate(r['steps'], 1):
    print(f"Step {i}: prompt {s['prompt_eval_tok_s']:.2f} tok/s, generation {s['generation_tok_s']:.2f} tok/s, wall {s['wall_ms']/1000:.1f}s")
PY
