#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
ROOT="$PWD"

SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$SDK/platform-tools/adb"
FLUTTER="${FLUTTER_BIN:-$HOME/sdk/flutter/bin/flutter}"
AUDIO="${1:-/home/coreys/Projects/dnd-chronicle/qa-audio/real-dnd.m4a}"
RUN="build/flutter-real-audio/$(date -u +%Y%m%d-%H%M%S)"
CACHE="${QA_CACHE_DIR:-$HOME/.cache/scribe-flutter-qa}"
WHISPER="$CACHE/ggml-base.en-q8_0.bin"
NOTES_MODEL="${NOTES_MODEL:-1.5}"
QA_NOTES_MODE="${QA_NOTES_MODE:-device}"
if [[ "$NOTES_MODEL" == 0.5 ]]; then
  QWEN_MODEL="$HOME/.cache/scribe-goblin-test-models/qwen2.5-0.5b-instruct-q4_k_m.gguf"
  QWEN_SHA="74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
  QWEN_URL=""
else
  QWEN_MODEL="$CACHE/qwen2.5-1.5b-instruct-q4_k_m.gguf"
  QWEN_SHA="6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e"
  QWEN_URL='https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf'
fi
mkdir -p "$RUN" "$CACHE"
[[ -s "$AUDIO" ]] || { echo "Missing audio: $AUDIO" >&2; exit 2; }

if [[ ! -s "$WHISPER" ]]; then
  cp /tmp/sg-bakeoff/models/ggml-base.en-q8_0.bin "$WHISPER"
fi
echo 'a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e  '"$WHISPER" | sha256sum -c -
if [[ ! -s "$QWEN_MODEL" && -n "$QWEN_URL" ]]; then
  curl --fail --location --retry 3 \
    "$QWEN_URL" -o "$QWEN_MODEL"
fi
echo "$QWEN_SHA  $QWEN_MODEL" | sha256sum -c -
ffmpeg -hide_banner -loglevel error -y -i "$AUDIO" -ac 1 -ar 16000 -c:a aac -b:a 32k "$RUN/input.m4a"

SERIAL="${ANDROID_SERIAL:-}"
EMULATOR_PID=""
if [[ -z "$SERIAL" ]]; then
  while read -r candidate state; do
    [[ "$candidate" == emulator-* && "$state" == device ]] || continue
    [[ "$("$ADB" -s "$candidate" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" == chronicle34 ]] || continue
    SERIAL="$candidate"
    break
  done < <("$ADB" devices | tail -n +2)
fi
if [[ -z "$SERIAL" ]]; then
  port=5554
  while "$ADB" devices | awk -v serial="emulator-$port" '$1==serial {found=1} END {exit !found}'; do port=$((port + 2)); done
  "$SDK/emulator/emulator" -avd chronicle34 -port "$port" -no-window -no-audio -no-snapshot-load -no-snapshot-save -no-boot-anim -gpu swiftshader_indirect -memory 3072 >"$RUN/emulator.log" 2>&1 &
  EMULATOR_PID=$!
  SERIAL="emulator-$port"
fi
cleanup() {
  rm -f app/integration_test/real_audio_qa.dart
  if [[ -n "$EMULATOR_PID" ]]; then
    "$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true
    wait "$EMULATOR_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT
timeout 600 "$ADB" -s "$SERIAL" wait-for-device
deadline=$((SECONDS + 600))
while (( SECONDS < deadline )) && [[ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed | tr -d '\r')" != 1 ]]; do sleep 1; done
[[ "$("$ADB" -s "$SERIAL" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" == chronicle34 ]]
export ANDROID_SERIAL="$SERIAL"
cp scripts/qa/real_audio_driver.dart app/integration_test/real_audio_qa.dart
"$ADB" shell settings put global window_animation_scale 0
"$ADB" shell settings put global transition_animation_scale 0
"$ADB" shell settings put global animator_duration_scale 0

(
  cd app
  "$FLUTTER" build apk --debug >"$ROOT/$RUN/build.log" 2>&1
  "$ADB" install -r build/app/outputs/flutter-apk/app-debug.apk >>"$ROOT/$RUN/build.log"
)
PACKAGE=com.scribegoblin.flutter
"$ADB" shell run-as "$PACKAGE" mkdir -p files/models files/qa
"$ADB" push "$WHISPER" /data/local/tmp/sg-whisper.bin >/dev/null
"$ADB" push "$QWEN_MODEL" /data/local/tmp/sg-qwen.gguf >/dev/null
"$ADB" push "$RUN/input.m4a" /data/local/tmp/sg-audio.m4a >/dev/null
"$ADB" push scripts/qa/fixtures/pcm-regression-440hz.m4a /data/local/tmp/sg-pcm-regression.m4a >/dev/null
"$ADB" shell run-as "$PACKAGE" cp /data/local/tmp/sg-whisper.bin files/models/ggml-base.en-q8_0.bin
"$ADB" shell run-as "$PACKAGE" cp /data/local/tmp/sg-qwen.gguf files/models/qwen2.5-1.5b-instruct-q4_k_m.gguf
"$ADB" shell run-as "$PACKAGE" cp /data/local/tmp/sg-audio.m4a files/qa-input.m4a
"$ADB" shell run-as "$PACKAGE" cp /data/local/tmp/sg-pcm-regression.m4a files/qa-pcm-regression.m4a
"$ADB" shell rm -f /data/local/tmp/sg-whisper.bin /data/local/tmp/sg-qwen.gguf /data/local/tmp/sg-audio.m4a /data/local/tmp/sg-pcm-regression.m4a
"$ADB" shell pm grant "$PACKAGE" android.permission.RECORD_AUDIO
"$ADB" shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS || true
MODEL_DEFINE=()
if [[ "$NOTES_MODEL" == 0.5 ]]; then MODEL_DEFINE+=(--dart-define=NOTES_MODEL_05=true); fi
if [[ "$QA_NOTES_MODE" == cloud ]]; then
  MODEL_DEFINE+=(--dart-define=CLOUD_PORT="${CLOUD_PORT:-18080}")
else
  MODEL_DEFINE+=(--dart-define=ON_DEVICE_NOTES=true)
fi
if [[ "${QA_PCM_ONLY:-0}" == 1 ]]; then MODEL_DEFINE+=(--dart-define=PCM_FIXTURE_ONLY=true); fi
if ! (cd app && timeout 75m "$FLUTTER" drive --driver=test_driver/integration_test.dart \
  --target=integration_test/real_audio_qa.dart -d "$SERIAL" \
  --keep-app-running \
  "${MODEL_DEFINE[@]}") >"$RUN/flutter.log" 2>&1; then
  if [[ "${QA_PCM_ONLY:-0}" == 1 ]] && "$ADB" shell run-as "$PACKAGE" test -s files/qa/pcm-regression.wav; then
    "$ADB" exec-out run-as "$PACKAGE" cat files/qa/pcm-regression.wav >"$RUN/pcm-regression.wav"
  fi
  cat "$RUN/flutter.log"
  exit 1
fi
if [[ "${QA_PCM_ONLY:-0}" == 1 ]]; then
  "$ADB" exec-out run-as "$PACKAGE" cat files/qa/pcm-regression.wav >"$RUN/pcm-regression.wav"
  echo "PCM fixture regression passed: $RUN"
  exit 0
fi
"$ADB" exec-out run-as "$PACKAGE" cat files/qa/transcript.txt >"$RUN/transcript.txt"
"$ADB" exec-out run-as "$PACKAGE" cat files/qa/decoded.wav >"$RUN/decoded.wav"
if "$ADB" shell run-as "$PACKAGE" test -s files/qa/notes.md; then
  "$ADB" exec-out run-as "$PACKAGE" cat files/qa/notes.md >"$RUN/notes.md"
  "$ADB" exec-out run-as "$PACKAGE" cat files/qa/player-notes.json >"$RUN/player-notes.json"
  "$ADB" exec-out run-as "$PACKAGE" cat files/qa/timings.json >"$RUN/timings.json"
else
  echo 'Flutter integration run ended without note artifacts' >"$RUN/notes-status.txt"
fi
echo "Run artifacts: $RUN"
