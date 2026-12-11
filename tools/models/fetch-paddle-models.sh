#!/usr/bin/env bash
# Downloads the bundled PaddleOCR models into androidApp/src/main/assets/ocr/ from the URLs pinned
# in androidApp/ocr-models.lock, and verifies each file's SHA-256 and size against the lock.
#
#   tools/models/fetch-paddle-models.sh
#
# A developer tool, run once: the verified files are committed, and the build never downloads
# anything (:androidApp:verifyOcrModels checks the committed files offline). A file that does not
# match the lock is deleted and the script fails.
set -euo pipefail

repo_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
lock="$repo_dir/androidApp/ocr-models.lock"
dest="$repo_dir/androidApp/src/main/assets/ocr"
mkdir -p "$dest"

# One "name url sha256 size" line per [section] of the lock.
entries="$(awk '
  /^[[:space:]]*(#|$)/ { next }
  /^\[.*\]$/ { if (name != "") print name, url, sha, size; name = substr($0, 2, length($0) - 2); url = sha = size = ""; next }
  {
    split($0, kv, "=")
    key = kv[1]; gsub(/[[:space:]]/, "", key)
    value = substr($0, index($0, "=") + 1); gsub(/^[[:space:]]+|[[:space:]]+$/, "", value)
    if (key == "url") url = value
    else if (key == "sha256") sha = value
    else if (key == "size") size = value
  }
  END { if (name != "") print name, url, sha, size }
' "$lock")"

if [ -z "$entries" ]; then
  echo "no models in $lock" >&2
  exit 1
fi

while read -r name url sha size; do
  if [ -z "$size" ]; then
    echo "$name: incomplete entry in $lock" >&2
    exit 1
  fi
  target="$dest/$name"
  echo "fetching $name"
  curl --fail --location --silent --show-error --output "$target.part" "$url"
  actual_size="$(wc -c < "$target.part" | tr -d '[:space:]')"
  actual_sha="$(shasum -a 256 "$target.part" | cut -d ' ' -f 1)"
  if [ "$actual_size" != "$size" ] || [ "$actual_sha" != "$sha" ]; then
    rm -f "$target.part"
    echo "$name: got $actual_size bytes, sha256 $actual_sha; the lock expects $size bytes, sha256 $sha" >&2
    exit 1
  fi
  mv "$target.part" "$target"
  echo "$name: verified ($size bytes)"
done <<< "$entries"
