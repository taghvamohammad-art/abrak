#!/usr/bin/env bash
# Downloads Vazirmatn (SIL OFL 1.1, by Saber Rastikerdar) into the shared UI module.
set -euo pipefail
dir="$(cd "$(dirname "$0")/.." && pwd)/ui/src/main/res/font"
mkdir -p "$dir"
base="https://raw.githubusercontent.com/rastikerdar/vazirmatn/master/fonts/ttf"
for w in Regular Medium Bold ExtraBold; do
  lower=$(echo "$w" | tr '[:upper:]' '[:lower:]')
  curl -fsSL "$base/Vazirmatn-$w.ttf" -o "$dir/vazirmatn_$lower.ttf"
done
ls -la "$dir"
