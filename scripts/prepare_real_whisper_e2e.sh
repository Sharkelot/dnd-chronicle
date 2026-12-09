#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${REAL_WHISPER_DIR:-$PWD/build/real-whisper}"
CACHE="${WHISPER_CACHE_DIR:-$HOME/.cache/scribe-whisper}"
MODEL="$CACHE/ggml-base.en-q8_0.bin"
SHA="a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e"
URL='https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q8_0.bin'
mkdir -p "$OUT" "$CACHE"
if [[ ! -s "$MODEL" ]] || [[ "$(shasum -a 256 "$MODEL" | cut -d' ' -f1)" != "$SHA" ]]; then
  curl --fail --location --retry 3 "$URL" -o "$MODEL.tmp"
  [[ "$(shasum -a 256 "$MODEL.tmp" | cut -d' ' -f1)" == "$SHA" ]]
  mv "$MODEL.tmp" "$MODEL"
fi
cp "$MODEL" "$OUT/ggml-base.en-q8_0.bin"
WAV="$OUT/speech.wav"
if [[ "$(uname)" == Darwin ]]; then
  say -v Samantha -o "$OUT/speech.aiff" 'The goblin guards the silver dragon in the tavern.'
  afconvert -f m4af -d aac -b 32000 "$OUT/speech.aiff" "$OUT/e2e-speech.m4a"
else
  command -v espeak-ng >/dev/null || { echo 'espeak-ng is required' >&2; exit 2; }
  espeak-ng -v en-us -s 135 -w "$WAV" 'The goblin guards the silver dragon in the tavern.'
  ffmpeg -hide_banner -loglevel error -y -i "$WAV" -ac 1 -ar 16000 -c:a aac -b:a 32k "$OUT/e2e-speech.m4a"
fi
rm -f "$WAV" "$OUT/speech.aiff"
echo "Prepared generated speech and verified Whisper model in $OUT"
