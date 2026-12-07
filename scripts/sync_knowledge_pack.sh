#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SOURCE="$ROOT/shared/knowledge-pack/dnd-glossary-v1.json"
for destination in \
    "$ROOT/app/assets/knowledge/dnd-glossary-v1.json" \
    "$ROOT/legacy-android/app/src/main/assets/knowledge/dnd-glossary-v1.json"; do
  mkdir -p "$(dirname "$destination")"
  cp "$SOURCE" "$destination"
done
