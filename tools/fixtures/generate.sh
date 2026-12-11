#!/usr/bin/env bash
# Regenerates the real OCR fixtures in core/fixtures/real from the screenshots next to them.
#
#   tools/fixtures/generate.sh vision   Apple Vision; needs only Xcode (swiftc) on macOS
#   tools/fixtures/generate.sh paddle   PaddleOCR v5 Cyrillic; needs Docker (network on the first image build)
#                                       and Xcode on macOS, because fixturegen annotates its output
#   tools/fixtures/generate.sh all      both (default)
#   tools/fixtures/generate.sh pixels   only the brightness pixel samples; needs only Xcode (swiftc)
#
# For every core/fixtures/real/<shot>.jpg it writes <shot>.<engine>.json. Every mode then rewrites
# <shot>.pixels.json from the committed engine fixtures: the decoded sRGB pixels that the brightness
# of a few lines was measured on, for LineBrightnessFixtureTest. Raw engine output and the compiled
# tool go to tools/fixtures/.out/ (ignored by git). Expected files are never touched.
set -euo pipefail

mode="${1:-all}"
case "$mode" in
  vision|paddle|all|pixels) ;;
  *) echo "usage: $0 [vision|paddle|all|pixels]" >&2; exit 2 ;;
esac

tool_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_dir="$(cd "$tool_dir/../.." && pwd)"
real_dir="$repo_dir/core/fixtures/real"
out_dir="$tool_dir/.out"
paddle_image="my-cashback-fixtures-paddle"
mkdir -p "$out_dir"

shopt -s nullglob
shots=("$real_dir"/*.jpg)
if [ ${#shots[@]} -eq 0 ]; then
  echo "no screenshots in $real_dir" >&2
  exit 1
fi

echo "building fixturegen"
xcrun swiftc -O -o "$out_dir/fixturegen" "$tool_dir/fixturegen.swift"

run_vision() {
  local image="$1" shot="$2"
  "$out_dir/fixturegen" vision "$image" > "$out_dir/$shot.vision.raw.json"
}

run_paddle() {
  local image="$1" shot="$2"
  docker run --rm --network none -v "$real_dir:/img:ro" "$paddle_image" "/img/$(basename "$image")" \
    > "$out_dir/$shot.paddle.raw.json"
}

engines=()
if [ "$mode" = vision ] || [ "$mode" = all ]; then
  engines+=(vision)
fi
if [ "$mode" = paddle ] || [ "$mode" = all ]; then
  engines+=(paddle)
  echo "building the PaddleOCR image"
  docker build --quiet -t "$paddle_image" "$tool_dir/paddle" > /dev/null
fi

# The guarded expansion keeps bash 3.2 (macOS) happy with an empty array under set -u.
for engine in ${engines[@]+"${engines[@]}"}; do
  for image in "${shots[@]}"; do
    shot="$(basename "$image" .jpg)"
    echo "$engine: $shot"
    "run_$engine" "$image" "$shot"
    "$out_dir/fixturegen" annotate "$image" "$out_dir/$shot.$engine.raw.json" > "$out_dir/$shot.$engine.json"
    mv "$out_dir/$shot.$engine.json" "$real_dir/$shot.$engine.json"
  done
done

for image in "${shots[@]}"; do
  shot="$(basename "$image" .jpg)"
  echo "pixels: $shot"
  "$out_dir/fixturegen" pixels "$image" "$real_dir/$shot.vision.json" "$real_dir/$shot.paddle.json" > "$out_dir/$shot.pixels.json"
  mv "$out_dir/$shot.pixels.json" "$real_dir/$shot.pixels.json"
done
