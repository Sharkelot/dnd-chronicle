#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$SDK/platform-tools/adb"
RUN="build/flutter-e2e/$(date -u +%Y%m%d-%H%M%S)"
STARTED_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
START_EPOCH="$(date +%s)"
mkdir -p "$RUN/screenshots"
SERIAL="${ANDROID_SERIAL:-}"
EMULATOR_PID=""
MOCK_PID=""
cleanup() {
  [[ -z "$MOCK_PID" ]] || kill "$MOCK_PID" 2>/dev/null || true
  if [[ -n "$EMULATOR_PID" ]]; then
    "$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true
    wait "$EMULATOR_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT
if [[ -z "$SERIAL" ]]; then
  "$SDK/emulator/emulator" -avd chronicle34 -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect >"$RUN/emulator.log" 2>&1 &
  EMULATOR_PID=$!
  SERIAL=emulator-5554
fi
export ANDROID_SERIAL="$SERIAL"
timeout 240 "$ADB" -s "$SERIAL" wait-for-device
while [[ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != 1 ]]; do sleep 1; done
AVD_NAME="$("$ADB" -s "$SERIAL" shell getprop ro.boot.qemu.avd_name | tr -d '\r')"
API_LEVEL="$("$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')"
ABI="$("$ADB" -s "$SERIAL" shell getprop ro.product.cpu.abi | tr -d '\r')"
"$ADB" shell settings put global window_animation_scale 0
"$ADB" shell settings put global transition_animation_scale 0
"$ADB" shell settings put global animator_duration_scale 0
MOCK_PORT="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1]);s.close()')"
python3 scripts/mock_openai.py "$MOCK_PORT" "$ROOT/$RUN/screenshots" >"$RUN/mock_openai.log" 2>&1 &
MOCK_PID=$!
sleep 1
 FLUTTER="${FLUTTER_BIN:-$HOME/sdk/flutter/bin/flutter}"
 [[ -x "$FLUTTER" ]] || FLUTTER="$(command -v flutter)"
(
  cd app
  "$FLUTTER" build apk --debug
  PACKAGE_PATH=""
  for attempt in {1..90}; do
    PACKAGE_PATH="$("$ADB" -s "$SERIAL" shell pm path com.android.shell 2>/dev/null | tr -d '\r')"
    [[ -n "$PACKAGE_PATH" ]] && break
    sleep 2
  done
  [[ -n "$PACKAGE_PATH" ]] || { echo 'Android package manager did not become ready' >&2; exit 1; }
  "$ADB" -s "$SERIAL" install -r build/app/outputs/flutter-apk/app-debug.apk
 if [[ "${REAL_WHISPER:-false}" == true ]]; then
   "$ADB" shell run-as com.scribegoblin.flutter mkdir -p files/models files/sessions
   "$ADB" push "$ROOT/build/real-whisper/ggml-base.en-q8_0.bin" /data/local/tmp/sg-whisper.bin >/dev/null
   "$ADB" push "$ROOT/build/real-whisper/e2e-speech.m4a" /data/local/tmp/sg-e2e-speech.m4a >/dev/null
   "$ADB" shell run-as com.scribegoblin.flutter cp /data/local/tmp/sg-whisper.bin files/models/ggml-base.en-q8_0.bin
   "$ADB" shell run-as com.scribegoblin.flutter cp /data/local/tmp/sg-e2e-speech.m4a files/sessions/e2e-speech.m4a
   "$ADB" shell rm -f /data/local/tmp/sg-whisper.bin /data/local/tmp/sg-e2e-speech.m4a
 fi
 "$ADB" shell pm grant com.scribegoblin.flutter android.permission.RECORD_AUDIO
 "$ADB" shell pm grant com.scribegoblin.flutter android.permission.POST_NOTIFICATIONS || true
 "$ADB" shell am start -n com.scribegoblin.flutter/com.scribegoblin.flutter.MainActivity >/dev/null
 sleep 2
 "$ADB" exec-out screencap -p >"$ROOT/$RUN/screenshots/01-launch.png"
 python3 -c 'from pathlib import Path; Path("build/integration_response_data.json").unlink(missing_ok=True)'
 "$FLUTTER" drive --driver=test_driver/integration_test.dart --target=integration_test/app_test.dart -d "$SERIAL" --dart-define=REAL_RECORDER="${REAL_RECORDER:-true}" --dart-define=REAL_WHISPER="${REAL_WHISPER:-false}" --dart-define=MOCK_OPENAI_PORT="$MOCK_PORT" >"$ROOT/$RUN/flutter.log" 2>&1 &
 DRIVE_PID=$!
 CAPTURED=0
 for attempt in {1..300}; do
   if ! kill -0 "$DRIVE_PID" 2>/dev/null; then
     wait "$DRIVE_PID" || { cat "$ROOT/$RUN/flutter.log"; exit 1; }
   fi
   if grep -q 'POST /e2e/capture-ready' "$ROOT/$RUN/mock_openai.log"; then
     "$ADB" exec-out screencap -p >"$ROOT/$RUN/screenshots/02-notes-export.png"
     CAPTURED=1
     break
   fi
   sleep 1
 done
 if ! wait "$DRIVE_PID"; then cat "$ROOT/$RUN/flutter.log"; exit 1; fi
 cat "$ROOT/$RUN/flutter.log"
 [[ "$CAPTURED" == 1 ]] || { echo 'integration screenshot marker was not observed' >&2; exit 1; }
)
"$ADB" logcat -d -v threadtime >"$RUN/logcat.txt"
cp app/build/integration_response_data.json "$RUN/integration_response_data.json"
python3 - "$RUN" "$AVD_NAME" "$API_LEVEL" "$ABI" "$STARTED_UTC" "$START_EPOCH" <<'PY'
import datetime,json,os,sys
run,avd,api,abi,started,started_epoch=sys.argv[1:]
duration=round(datetime.datetime.now().timestamp()-float(started_epoch),2)
report=json.load(open('app/build/integration_response_data.json'))
cases=report.get('executed_cases',[])
if not report.get('executed_test') or not cases: raise SystemExit('integration response did not report executed tests and cases')
manifest={'schema':'dnd-chronicle-e2e/1','run_id':os.path.basename(run),'started_utc':started,'finished_utc':datetime.datetime.now(datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ'),'git_commit':os.popen('git rev-parse HEAD').read().strip(),'app_version':'0.4.0+5','device':{'avd':avd or 'external-emulator','api':int(api),'abi':abi},'command':'scripts/run_e2e_android.sh','exit_code':0,'totals':{'tests':1,'passed':1,'failed':0,'skipped':0,'duration_s':duration},'tests':[{'class':'FlutterIntegrationTest','name':report['executed_test'],'verdict':'pass','duration_s':duration}],'cases':cases,'artifacts':{'flutter_log':'flutter.log','logcat':'logcat.txt','mock_server_log':'mock_openai.log','integration_response_data':'integration_response_data.json','screenshots':['screenshots/01-launch.png','screenshots/02-notes-export.png']}}
with open(os.path.join(run,'manifest.json'),'w') as f: json.dump(manifest,f,indent=2)
PY
echo "Artifacts: $RUN"
