"""Checks that the reference PaddleOCR pipeline gives the same lines without the orientation classifier.

The Android app bundles the reference detector and recognition models but not the text-line
orientation classifier (screenshots are upright). This runs the reference (rapidocr, the same
PARAMS as paddle_ocr.py) on every screenshot twice, with use_cls=True (the default, which wrote the
committed fixtures) and with use_cls=False, and diffs each run's lines against the committed
<shot>.paddle.json: the same lines in the same order, the same text, and the box and confidence
equal at the fixtures' 4-decimal precision. It also prints the SHA-256 of the ONNX models the
image holds, to tie the run to androidApp/ocr-models.lock.

Run from the repository root, offline, in the fixture image (tools/fixtures/generate.sh builds it):

  docker run --rm --network none \
    -v "$PWD/core/fixtures/real:/img:ro" -v "$PWD/tools/fixtures/paddle:/tools:ro" \
    --entrypoint python my-cashback-fixtures-paddle /tools/no_cls_check.py /img

Exits 0 when the use_cls=False run matches the fixtures, 1 otherwise.
"""

import glob
import hashlib
import importlib.metadata
import json
import os
import sys

import rapidocr
from rapidocr import RapidOCR

from paddle_ocr import PARAMS, recognise

# The fixtures hold 4 decimals; anything beyond half a unit plus float noise is a real difference.
TOLERANCE = 0.00006


def model_hashes():
    root = os.path.dirname(rapidocr.__file__)
    hashes = {}
    for path in sorted(glob.glob(os.path.join(root, "**", "*.onnx"), recursive=True)):
        with open(path, "rb") as model:
            hashes[os.path.relpath(path, root)] = hashlib.sha256(model.read()).hexdigest()
    return hashes


def diff(actual, expected):
    """Differences between a run's lines and the committed fixture lines, as readable strings."""
    problems = []
    a_lines, e_lines = actual["lines"], expected["lines"]
    if actual["image"] != expected["image"]:
        problems.append(f"image size {actual['image']} != {expected['image']}")
    if len(a_lines) != len(e_lines):
        problems.append(f"{len(a_lines)} lines != {len(e_lines)} committed")
    worst = 0.0
    for index, (a, e) in enumerate(zip(a_lines, e_lines)):
        if a["text"] != e["text"]:
            problems.append(f"line {index}: text {a['text']!r} != {e['text']!r}")
        for side in ("left", "top", "right", "bottom"):
            delta = abs(a["box"][side] - e["box"][side])
            worst = max(worst, delta)
            if delta > TOLERANCE:
                problems.append(f"line {index}: box.{side} {a['box'][side]:.6f} != {e['box'][side]:.4f}")
        delta = abs(a["confidence"] - e["confidence"])
        worst = max(worst, delta)
        if delta > TOLERANCE:
            problems.append(f"line {index}: confidence {a['confidence']:.6f} != {e['confidence']:.4f}")
    return problems, worst


def main(argv):
    if len(argv) != 2:
        sys.exit("usage: no_cls_check.py <dir with <shot>.jpg and <shot>.paddle.json>")
    shots = sorted(glob.glob(os.path.join(argv[1], "*.jpg")))
    if not shots:
        sys.exit(f"no screenshots in {argv[1]}")

    versions = {package: importlib.metadata.version(package) for package in ("rapidocr", "onnxruntime")}
    print(" ".join(f"{package} {version}" for package, version in versions.items()) + "; models in the image:")
    for name, digest in model_hashes().items():
        print(f"  {digest}  {name}")

    engine = RapidOCR(params=PARAMS)
    runs = {
        "use_cls=True": lambda path: engine(path),
        "use_cls=False": lambda path: engine(path, use_cls=False),
    }
    failed = {name: False for name in runs}
    for shot in shots:
        name = os.path.splitext(os.path.basename(shot))[0]
        with open(os.path.join(argv[1], f"{name}.paddle.json"), encoding="utf-8") as fixture:
            expected = json.load(fixture)
        for run, call in runs.items():
            problems, worst = diff(recognise(call, shot), expected)
            status = "same" if not problems else "DIFFERENT"
            print(f"{name} {run}: {status} ({len(expected['lines'])} lines, max deviation {worst:.6f})")
            for problem in problems:
                print(f"    {problem}")
            failed[run] = failed[run] or bool(problems)

    for run, bad in failed.items():
        print(f"{run}: {'differs from' if bad else 'matches'} the committed paddle fixtures")
    sys.exit(1 if failed["use_cls=False"] else 0)


if __name__ == "__main__":
    main(sys.argv)
