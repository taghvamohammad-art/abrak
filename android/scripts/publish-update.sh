#!/usr/bin/env bash
# Publishes one CI build as an in-app update (docs/PROTOCOL.md "Update index"):
#   1. bsdiff patches from the last few published versions to this one,
#   2. a GitHub release "v<N>" in abrak-config with the APKs and patches,
#   3. updates/index.json in abrak-config, signed with the update key.
# The apps find the index on the server's mirror or on GitHub and install it.
#
# usage: publish-update.sh <apk dir> <abrak-config checkout> <abrakctl>
# env:   ABRAK_VERSION_CODE, ABRAK_UPDATE_KEY, GH_TOKEN (push to abrak-config)
set -euo pipefail

apk_dir=$1
cfg=$2
ctl=$3
n=$ABRAK_VERSION_CODE
repo=taghvamohammad-art/abrak-config
base="https://github.com/$repo/releases/download"
keep=3 # how many older versions get a patch

work=$(mktemp -d)
mkdir -p "$cfg/updates"

# Older releases, newest first: v12 v11 v10 …
prev=$(gh release list -R "$repo" --limit 30 --json tagName -q '.[].tagName' \
  | sed -n 's/^v\([0-9][0-9]*\)$/\1/p' | sort -rn | awk -v n="$n" '$1 < n' | head -n "$keep")
echo "previous versions: ${prev:-none}"

index_in=""
[ -s "$cfg/updates/index.json" ] && index_in="$cfg/updates/index.json"
assets=()

for app in ir.abrak.kid ir.abrak.parent; do
  case $app in
    ir.abrak.kid) name=abrak-kid ;;
    ir.abrak.parent) name=kodakban-parent ;;
  esac
  new="$apk_dir/$name-$n.apk"
  if [ ! -f "$new" ]; then
    echo "::warning::$new not found; $app is not published"
    continue
  fi
  assets+=("$new")

  patch_args=()
  for p in $prev; do
    if ! gh release download "v$p" -R "$repo" -p "$name-$p.apk" -D "$work" --clobber 2>/dev/null; then
      echo "no $name-$p.apk in v$p"
      continue
    fi
    patch="$work/$name-$p-to-$n.patch"
    bsdiff "$work/$name-$p.apk" "$new" "$patch"
    echo "$name $p -> $n: patch $(stat -c %s "$patch") bytes, apk $(stat -c %s "$new") bytes"
    assets+=("$patch")
    patch_args+=(-patch "$p:$work/$name-$p.apk:$patch:$base/v$n/$(basename "$patch")")
  done

  out="$work/index-$name.json"
  "$ctl" release -key env:ABRAK_UPDATE_KEY ${index_in:+-index "$index_in"} \
    -app "$app" -version-code "$n" -version-name "0.1.$n" \
    -apk "$new" -apk-url "$base/v$n/$name-$n.apk" \
    "${patch_args[@]}" -out "$out"
  index_in=$out
done

if [ ${#assets[@]} -eq 0 ]; then
  echo "::error::nothing to publish"
  exit 1
fi

# Files first, so every URL in the index already works when the index goes live.
gh release create "v$n" -R "$repo" --title "0.1.$n" \
  --notes "نسخه‌ی 0.1.$n ابرک و کودک‌بان (ساخت خودکار)." "${assets[@]}"

cp "$index_in" "$cfg/updates/index.json"
cd "$cfg"
git config user.name "abrak-ci"
git config user.email "abrak-ci@users.noreply.github.com"
git add updates/index.json
git commit -m "updates: 0.1.$n"
git push
echo "published 0.1.$n"
