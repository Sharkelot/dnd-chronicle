#!/usr/bin/env bash
set -uo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="$SDK/platform-tools/adb"
EMULATOR="$SDK/emulator/emulator"
TS="$(date -u +%Y%m%d-%H%M%S)"
RUN="build/e2e-artifacts/$TS"
mkdir -p "$RUN/junit" "$RUN/screenshots"
ln -sfn "$TS" build/e2e-artifacts/latest
STARTED="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
MOCK_PID=""
EMULATOR_PID=""
EXIT_CODE=1
COMMAND="cd legacy-android && ./gradlew connectedDebugAndroidTest -Pabis=arm64-v8a,x86_64 -Pandroid.testInstrumentationRunnerArguments.mockPort=<port>"

mkdir -p build/e2e-artifacts
rm -rf legacy-android/app/build/outputs/androidTest-results/connected
PORT="$(python3 -c 'import socket;s=socket.socket();s.bind(("",0));print(s.getsockname()[1]);s.close()')"
COMMAND="cd legacy-android && ./gradlew connectedDebugAndroidTest -Pabis=arm64-v8a,x86_64 -Pandroid.testInstrumentationRunnerArguments.mockPort=$PORT"
if [[ -n "${E2E_CLASS:-}" ]]; then COMMAND+=" -Pandroid.testInstrumentationRunnerArguments.class=$E2E_CLASS"; fi
python3 scripts/mock_openai.py "$PORT" "$RUN/screenshots" >"$RUN/mock_openai.log" 2>&1 & MOCK_PID=$!

cleanup() {
  if [[ -n "$MOCK_PID" ]]; then kill "$MOCK_PID" 2>/dev/null || true; wait "$MOCK_PID" 2>/dev/null || true; fi
  if [[ -n "$EMULATOR_PID" && "${E2E_KEEP_EMULATOR:-0}" != 1 ]]; then "$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true; wait "$EMULATOR_PID" 2>/dev/null || true; fi
}
trap cleanup EXIT

SERIAL=""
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
if ! timeout 60 "$ADB" -s "$SERIAL" wait-for-device; then echo "device $SERIAL did not appear within 60s" >&2; exit 1; fi
BOOTED=0
BOOT_DEADLINE=$((SECONDS + 240))
while (( SECONDS < BOOT_DEADLINE )); do
  if [[ "$("$ADB" -s "$SERIAL" shell getprop ro.boot.qemu.avd_name 2>/dev/null | tr -d '\r')" == chronicle34 &&
        "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; then
    BOOTED=1
    break
  fi
  if [[ -n "$EMULATOR_PID" ]] && ! kill -0 "$EMULATOR_PID" 2>/dev/null; then break; fi
  sleep 1
done
if [[ "$BOOTED" != 1 ]]; then
  echo "emulator did not finish booting within 240s" >&2
  tail -80 "$RUN/emulator.log" 2>/dev/null || true
  EXIT_CODE=1
else
  "$ADB" shell settings put global window_animation_scale 0
  "$ADB" shell settings put global transition_animation_scale 0
  "$ADB" shell settings put global animator_duration_scale 0
  if (cd legacy-android && ./gradlew assembleDebug assembleDebugAndroidTest -Pabis=arm64-v8a,x86_64) >"$RUN/gradle.log" 2>&1; then EXIT_CODE=0; else EXIT_CODE=$?; fi
  if [[ "$EXIT_CODE" -eq 0 ]]; then
    "$ADB" install -r legacy-android/app/build/outputs/apk/debug/app-debug.apk >>"$RUN/gradle.log" 2>&1
    "$ADB" install -r legacy-android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >>"$RUN/gradle.log" 2>&1
    "$ADB" shell pm grant com.scribegoblin android.permission.RECORD_AUDIO
    "$ADB" shell pm grant com.scribegoblin android.permission.POST_NOTIFICATIONS
    "$ADB" shell run-as com.scribegoblin mkdir -p files/models
    MODEL_CACHE="$HOME/.cache/dnd-chronicle"
    MODEL_ZIP="$MODEL_CACHE/vosk-model-small-en-us-0.15.zip"
    MODEL_DIR="$MODEL_CACHE/vosk-model-small-en-us-0.15"
    MODEL_SHA="30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
    mkdir -p "$MODEL_CACHE"
    if [[ ! -f "$MODEL_ZIP" ]] || [[ "$(sha256sum "$MODEL_ZIP" | cut -d' ' -f1)" != "$MODEL_SHA" ]]; then
      curl --fail --location --retry 3 "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip" -o "$MODEL_ZIP.tmp"
      echo "$MODEL_SHA  $MODEL_ZIP.tmp" | sha256sum --check
      mv "$MODEL_ZIP.tmp" "$MODEL_ZIP"
    fi
    if [[ ! -f "$MODEL_DIR/am/final.mdl" ]]; then unzip -q -o "$MODEL_ZIP" -d "$MODEL_CACHE"; fi
    CLIP_DIR="$MODEL_CACHE/testclips"
    mkdir -p "$CLIP_DIR"
    if [[ ! -s "$CLIP_DIR/clip16k.m4a" || ! -s "$CLIP_DIR/clip44st.m4a" ]]; then
      espeak-ng -w "$CLIP_DIR/speech.wav" "The party wizard bought a magic sword from the old dwarf and found a golden key."
      ffmpeg -y -loglevel error -i "$CLIP_DIR/speech.wav" -ar 16000 -ac 1 -c:a aac -b:a 32k "$CLIP_DIR/clip16k.m4a"
      ffmpeg -y -loglevel error -i "$CLIP_DIR/speech.wav" -ar 44100 -ac 2 -c:a aac -b:a 96k "$CLIP_DIR/clip44st.m4a"
    fi
    "$ADB" shell rm -rf /data/local/tmp/dnd-vosk-model /data/local/tmp/dnd-testclips
    "$ADB" shell mkdir -p /data/local/tmp/dnd-vosk-model /data/local/tmp/dnd-testclips
    "$ADB" push "$MODEL_DIR/." /data/local/tmp/dnd-vosk-model/ >/dev/null
    "$ADB" push "$CLIP_DIR/clip16k.m4a" "$CLIP_DIR/clip44st.m4a" /data/local/tmp/dnd-testclips/ >/dev/null
    "$ADB" shell run-as com.scribegoblin rm -rf files/models/vosk-small-en files/testclips
    "$ADB" shell run-as com.scribegoblin mkdir -p files/models files/testclips
    "$ADB" shell run-as com.scribegoblin cp -r /data/local/tmp/dnd-vosk-model/. files/models/vosk-small-en/
    "$ADB" shell run-as com.scribegoblin cp -r /data/local/tmp/dnd-testclips/. files/testclips/
    TEST_LLM="$HOME/.cache/scribe-goblin-test-models/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    TEST_LLM_SHA="74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
    if [[ -f "$TEST_LLM" ]] && [[ "$(sha256sum "$TEST_LLM" | cut -d' ' -f1)" == "$TEST_LLM_SHA" ]]; then
      "$ADB" push "$TEST_LLM" /data/local/tmp/scribe-goblin-test.gguf >/dev/null
      "$ADB" shell run-as com.scribegoblin cp /data/local/tmp/scribe-goblin-test.gguf files/models/llm.gguf
      "$ADB" shell rm -f /data/local/tmp/scribe-goblin-test.gguf
    else
      echo "Real-engine tests will skip: verified test GGUF missing at $TEST_LLM"
      "$ADB" shell run-as com.scribegoblin rm -f files/models/llm.gguf
    fi
    AUDIO_VTT="$PWD/qa-audio/jL1xWl7udUk.en-orig.vtt"
    if [[ -f "$AUDIO_VTT" ]]; then
      python3 - "$AUDIO_VTT" "$RUN/local-llm-smoke.txt" <<'PY'
import html, re, sys
def seconds(value):
    h, m, s = value.split(":")
    return int(h) * 3600 + int(m) * 60 + float(s.replace(",", "."))
vtt, output = sys.argv[1:]
lines = []
for block in open(vtt, encoding="utf-8").read().split("\n\n"):
    cue = block.splitlines()
    timing = next((line for line in cue if "-->" in line), None)
    if not timing:
        continue
    start, end = (part.strip().split()[0] for part in timing.split("-->"))
    if seconds(start) < 600 or seconds(end) > 720 or not 0 < seconds(end) - seconds(start) <= 0.011:
        continue
    text = " ".join(cue[cue.index(timing) + 1:])
    text = html.unescape(re.sub(r"<[^>]*>", "", text))
    text = re.sub(r"\s+", " ", text).strip()
    if text:
        lines.append(text)
with open(output, "w", encoding="utf-8") as f:
    f.write("\n".join(lines))
print(f"Prepared reduced real-audio smoke transcript: {len(' '.join(lines).split())} words")
PY
      if [[ -s "$RUN/local-llm-smoke.txt" ]]; then
        "$ADB" push "$RUN/local-llm-smoke.txt" /data/local/tmp/scribe-goblin-smoke.txt >/dev/null
        "$ADB" shell run-as com.scribegoblin cp /data/local/tmp/scribe-goblin-smoke.txt files/local-llm-smoke.txt
        "$ADB" shell rm -f /data/local/tmp/scribe-goblin-smoke.txt
      fi
    fi
    rm -rf legacy-android/app/build/outputs/androidTest-results/connected
  fi
  set +e
  if [[ "$EXIT_CODE" -eq 0 ]]; then timeout 45m env ANDROID_SERIAL="$SERIAL" bash -c "$COMMAND" 2>&1 | tee -a "$RUN/gradle.log"; EXIT_CODE=${PIPESTATUS[0]}; fi
  set -e
fi

RESULTS=legacy-android/app/build/outputs/androidTest-results/connected
if [[ -d "$RESULTS" ]]; then cp -R "$RESULTS"/. "$RUN/junit/"; fi
mkdir -p "$RUN/screenshots"
timeout 10 "$ADB" logcat -d -v threadtime > "$RUN/logcat.txt" 2>&1 || true

python3 - "$RUN" "$TS" "$STARTED" "$COMMAND" "$EXIT_CODE" <<'PY'
import datetime, glob, json, os, sys, time, xml.etree.ElementTree as ET
run, ts, started, command, code = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4], int(sys.argv[5])
tests=[]
for path in glob.glob(os.path.join(run,"junit","**","*.xml"), recursive=True):
    try: root=ET.parse(path).getroot()
    except ET.ParseError: continue
    for case in root.iter("testcase"):
        failure=case.find("failure")
        if failure is None: failure=case.find("error")
        skipped=case.find("skipped")
        verdict="skip" if skipped is not None else "fail" if failure is not None else "pass"
        classname=case.get("classname","")
        simple=classname.rsplit(".",1)[-1]
        shots=[]
        shotdir=os.path.join(run,"screenshots",simple,case.get("name",""))
        if os.path.isdir(shotdir):
            shots=[os.path.relpath(os.path.join(shotdir,n),run) for n in sorted(os.listdir(shotdir)) if n.endswith(".png")]
        tests.append({"class":classname,"name":case.get("name",""),"verdict":verdict,
          "duration_s":float(case.get("time",0)),"failure_message":((failure.get("message") or "") + "\n" + (failure.text or ""))[:2000] if failure is not None else None,
          "screenshots":shots,"junit_xml":os.path.relpath(path,run)})
totals={"tests":len(tests),"passed":sum(t["verdict"]=="pass" for t in tests),"failed":sum(t["verdict"]=="fail" for t in tests),"skipped":sum(t["verdict"]=="skip" for t in tests),"duration_s":round(sum(t["duration_s"] for t in tests),2)}
manifest={"schema":"dnd-chronicle-e2e/1","run_id":ts,"started_utc":started,"finished_utc":datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
 "git_commit":os.popen("git rev-parse HEAD").read().strip(),"app_version":"0.2.0-beta","device":{"avd":"chronicle34","api":34,"abi":"x86_64"},
 "command":command,"exit_code":code,"totals":totals,"tests":tests,"artifacts":{"logcat":"logcat.txt","gradle_log":"gradle.log","mock_server_log":"mock_openai.log"},
 "limitations":["Real local-engine tests skip when the external tiny GGUF is absent or has a mismatched SHA-256"]}
with open(os.path.join(run,"manifest.json"),"w") as f: json.dump(manifest,f,indent=2)
print("E2E totals: tests={tests} passed={passed} failed={failed} skipped={skipped} duration_s={duration_s:.2f}".format(**totals))
PY
echo "Artifacts: $RUN"
exit "$EXIT_CODE"
