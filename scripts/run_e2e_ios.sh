#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../app"
ROOT="$PWD/.."
FLUTTER="${FLUTTER_BIN:-$HOME/sdk/flutter/bin/flutter}"
[[ -x "$FLUTTER" ]] || FLUTTER="$(command -v flutter)"
DEVICE="${IOS_SIMULATOR:-$(xcrun simctl list devices available | sed -n 's/.*(\([A-F0-9-]\{36\}\)).*/\1/p' | head -1)}"
[[ -n "$DEVICE" ]] || { echo 'No available iOS simulator found' >&2; exit 1; }
RUN="$PWD/../build/flutter-e2e/ios-$(date -u +%Y%m%d-%H%M%S)"
mkdir -p "$RUN/screenshots"
STARTED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
MOCK_PORT="$(python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1]);s.close()')"
python3 "$ROOT/scripts/mock_openai.py" "$MOCK_PORT" "$RUN/screenshots" >"$RUN/mock_openai.log" 2>&1 &
MOCK_PID=$!
trap 'kill "$MOCK_PID" 2>/dev/null || true' EXIT
xcrun simctl boot "$DEVICE" 2>/dev/null || true
xcrun simctl bootstatus "$DEVICE" -b
"$FLUTTER" build ios --simulator --no-codesign
xcrun simctl install "$DEVICE" build/ios/iphonesimulator/Runner.app
if [[ "${REAL_WHISPER:-false}" == true ]]; then
  APP_DATA="$(xcrun simctl get_app_container "$DEVICE" com.scribegoblin.flutter data)"
  mkdir -p "$APP_DATA/Library/Application Support/models" "$APP_DATA/Library/Application Support/sessions"
  cp "$ROOT/build/real-whisper/ggml-base.en-q8_0.bin" "$APP_DATA/Library/Application Support/models/ggml-base.en-q8_0.bin"
  cp "$ROOT/build/real-whisper/e2e-speech.m4a" "$APP_DATA/Library/Application Support/sessions/e2e-speech.m4a"
fi
xcrun simctl privacy "$DEVICE" grant microphone com.scribegoblin.flutter
xcrun simctl launch "$DEVICE" com.scribegoblin.flutter >/dev/null
sleep 2
xcrun simctl io "$DEVICE" screenshot "$RUN/screenshots/01-launch.png"
python3 -c 'from pathlib import Path; Path("build/integration_response_data.json").unlink(missing_ok=True)'
"$FLUTTER" drive --driver=test_driver/integration_test.dart --target=integration_test/app_test.dart -d "$DEVICE" --dart-define=REAL_RECORDER=true --dart-define=REAL_WHISPER="${REAL_WHISPER:-false}" --dart-define=MOCK_OPENAI_PORT="$MOCK_PORT" >"$RUN/flutter.log" 2>&1 &
DRIVE_PID=$!
CAPTURED=0
for attempt in {1..900}; do
  if ! kill -0 "$DRIVE_PID" 2>/dev/null; then
    wait "$DRIVE_PID" || { cat "$RUN/flutter.log"; exit 1; }
  fi
  if grep -q 'POST /e2e/capture-ready' "$RUN/mock_openai.log"; then
    xcrun simctl io "$DEVICE" screenshot "$RUN/screenshots/02-notes-export.png"
    CAPTURED=1
    break
  fi
  sleep 1
done
if ! wait "$DRIVE_PID"; then cat "$RUN/flutter.log"; exit 1; fi
cat "$RUN/flutter.log"
[[ "$CAPTURED" == 1 ]] || { echo 'integration screenshot marker was not observed' >&2; exit 1; }
xcrun simctl spawn "$DEVICE" log show --last 5m --style compact >"$RUN/simulator.log" 2>&1 || true
cp build/integration_response_data.json "$RUN/integration_response_data.json"
python3 - "$RUN" "$STARTED" "$DEVICE" <<'PY'
import datetime,json,os,sys
run,started,device=sys.argv[1:]
report=json.load(open('build/integration_response_data.json'))
cases=report.get('executed_cases',[])
if not report.get('executed_test') or not cases: raise SystemExit('integration response did not report executed tests and cases')
manifest={'schema':'dnd-chronicle-e2e/1','run_id':os.path.basename(run),'started_utc':started,'finished_utc':datetime.datetime.now(datetime.timezone.utc).isoformat(),'git_commit':os.popen('git rev-parse HEAD').read().strip(),'app_version':'0.4.0+5','device':{'simulator':device},'command':'scripts/run_e2e_ios.sh','exit_code':0,'totals':{'tests':1,'passed':1,'failed':0,'skipped':0,'duration_s':0},'tests':[{'class':'FlutterIntegrationTest','name':report['executed_test'],'verdict':'pass'}],'cases':cases,'artifacts':{'flutter_log':'flutter.log','simulator_log':'simulator.log','mock_server_log':'mock_openai.log','integration_response_data':'integration_response_data.json','screenshots':['screenshots/01-launch.png','screenshots/02-notes-export.png']}}
with open(os.path.join(run,'manifest.json'),'w') as f: json.dump(manifest,f,indent=2)
PY
echo "Artifacts: $RUN"
