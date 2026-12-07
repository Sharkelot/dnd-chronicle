#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$SDK/platform-tools/adb"
EMULATOR="$SDK/emulator/emulator"
TS="$(date -u +%Y%m%d-%H%M%S)"
RUN="build/real-audio/$TS"
mkdir -p "$RUN"
ln -sfn "$TS" build/real-audio/latest
AUDIO="${1:-qa-audio/real-dnd.m4a}"
MODEL_CACHE="$HOME/.cache/dnd-chronicle"
MODEL_DIR="$MODEL_CACHE/vosk-model-small-en-us-0.15"
MODEL_ZIP="$MODEL_CACHE/vosk-model-small-en-us-0.15.zip"
MODEL_SHA="30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
[[ -s "$AUDIO" ]] || { echo "Missing audio: $AUDIO" >&2; exit 2; }
SOURCE_SECONDS="$(ffprobe -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 "$AUDIO")"
awk -v d="$SOURCE_SECONDS" 'BEGIN { exit !(d > 0 && d <= 600.5) }' || { echo "Clip must be at most 10 minutes: $SOURCE_SECONDS s" >&2; exit 2; }
ffmpeg -y -v error -i "$AUDIO" -ac 1 -ar 16000 -c:a aac -b:a 32k "$RUN/input.m4a"
if [[ ! -f "$MODEL_ZIP" ]] || [[ "$(sha256sum "$MODEL_ZIP" | cut -d' ' -f1)" != "$MODEL_SHA" ]]; then
  mkdir -p "$MODEL_CACHE"
  curl --fail --location --retry 3 https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip -o "$MODEL_ZIP.tmp"
  echo "$MODEL_SHA  $MODEL_ZIP.tmp" | sha256sum --check
  mv "$MODEL_ZIP.tmp" "$MODEL_ZIP"
fi
[[ -f "$MODEL_DIR/am/final.mdl" ]] || unzip -q -o "$MODEL_ZIP" -d "$MODEL_CACHE"
EMULATOR_PID=""
SERIAL=""
cleanup() { if [[ -n "$EMULATOR_PID" ]]; then "$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true; wait "$EMULATOR_PID" 2>/dev/null || true; fi; }
trap cleanup EXIT
while read -r candidate state; do
  [[ "$candidate" == emulator-* && "$state" == device ]] || continue
  if [[ "$("$ADB" -s "$candidate" shell getprop ro.boot.qemu.avd_name 2>/dev/null | tr -d '\r')" == chronicle34 ]]; then SERIAL="$candidate"; break; fi
done < <("$ADB" devices | tail -n +2)
if [[ -z "$SERIAL" ]]; then
  port=5554
  while "$ADB" devices | awk -v serial="emulator-$port" '$1==serial {found=1} END {exit !found}'; do port=$((port + 2)); done
  "$EMULATOR" -avd chronicle34 -port "$port" -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect -memory 3072 >"$RUN/emulator.log" 2>&1 &
  EMULATOR_PID=$!
  SERIAL="emulator-$port"
fi
export ANDROID_SERIAL="$SERIAL"
timeout 60 "$ADB" -s "$SERIAL" wait-for-device
BOOT_DEADLINE=$((SECONDS + 240))
while (( SECONDS < BOOT_DEADLINE )) && [[ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != 1 ]]; do sleep 1; done
[[ "$("$ADB" -s "$SERIAL" shell getprop ro.boot.qemu.avd_name | tr -d '\r')" == chronicle34 && "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed | tr -d '\r')" == 1 ]] || { echo "chronicle34 did not boot within 240s" >&2; exit 1; }
./gradlew assembleDebug assembleDebugAndroidTest -Pabis=arm64-v8a,x86_64 >"$RUN/gradle.log" 2>&1
"$ADB" install -r app/build/outputs/apk/debug/app-debug.apk >>"$RUN/gradle.log"
"$ADB" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >>"$RUN/gradle.log"
"$ADB" shell pm grant com.scribegoblin android.permission.RECORD_AUDIO
"$ADB" shell mkdir -p /data/local/tmp/dnd-real-audio/model /data/local/tmp/dnd-real-audio/input
"$ADB" push "$MODEL_DIR/." /data/local/tmp/dnd-real-audio/model/ >/dev/null
"$ADB" push "$RUN/input.m4a" /data/local/tmp/dnd-real-audio/input/input.m4a >/dev/null
"$ADB" shell run-as com.scribegoblin mkdir -p files/models/vosk-small-en files/real-audio
"$ADB" shell run-as com.scribegoblin cp -r /data/local/tmp/dnd-real-audio/model/. files/models/vosk-small-en/
"$ADB" shell run-as com.scribegoblin cp /data/local/tmp/dnd-real-audio/input/input.m4a files/real-audio/input.m4a
"$ADB" shell run-as com.scribegoblin rm -rf files/real-audio/output
DURATION_MS="$(ffprobe -v error -show_entries format=duration -of default=noprint_wrappers=1:nokey=1 "$RUN/input.m4a" | awk '{printf "%d",$1*1000}')"
"$ADB" logcat -c
if ! timeout 30m "$ADB" -s "$SERIAL" shell am instrument -w \
  -e class com.scribegoblin.e2e.RealAudioTest \
  -e durationMs "$DURATION_MS" \
  -e participants Player1:Aria%0APlayer2:Bram \
  com.scribegoblin.test/androidx.test.runner.AndroidJUnitRunner >"$RUN/test.log" 2>&1; then
  cat "$RUN/test.log"
  "$ADB" logcat -d -v threadtime >"$RUN/logcat.txt" 2>&1 || true
  exit 1
fi
cat "$RUN/test.log"
"$ADB" pull /sdcard/Android/data/com.scribegoblin/files/real-audio/output "$RUN/" >/dev/null
cat >"$RUN/manifest.json" <<EOF
{
  "schema": "dnd-chronicle-real-audio/1",
  "run_id": "$TS",
  "source": {"title": "D&D Forgotten Realms Official One Shot - Adventures in Faerûn w/ Dungeon Master Aabria Iyengar", "url": "https://www.youtube.com/watch?v=jL1xWl7udUk", "section_start": "00:10:00", "section_end": "00:20:00"},
  "path": "file-based SegmentEntity -> TranscriptionService -> local Vosk -> cloud NotesPipeline/Gemma",
  "audio_duration_ms": $DURATION_MS,
  "audio_internal_only": true,
  "model": "gemma-4-e4b-it",
  "artifacts": {"transcript": "output/transcript.txt", "notes": "output/notes.md", "player_notes": "output/player-notes.json", "timings": "output/timings.json"}
}
EOF
echo "Real audio run: $RUN"
cat "$RUN/output/timings.json"
