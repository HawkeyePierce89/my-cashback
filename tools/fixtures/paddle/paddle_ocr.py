"""PaddleOCR v5 (Cyrillic, mobile) through rapidocr, printing raw OCR JSON for fixturegen.

Usage inside the container:
  python paddle_ocr.py <image>      print raw OCR JSON for one image to stdout
  python paddle_ocr.py --warmup     instantiate the engine once, downloading the models (image build)

Raw OCR JSON: {"engine": "paddle", "image": {"width", "height"},
               "lines": [{"text", "box": {"left", "top", "right", "bottom"}, "confidence"}]}
Boxes are the bounding rectangle of the engine's pixel quadrilateral divided by the image size
(top-left origin), as documented in docs/parser-input.md.
"""

import json
import sys

import numpy

from PIL import Image
from rapidocr import LangRec, ModelType, OCRVersion, RapidOCR

PARAMS = {
    "Rec.lang_type": LangRec.CYRILLIC,
    "Rec.ocr_version": OCRVersion.PPOCRV5,
    "Rec.model_type": ModelType.MOBILE,
    "Global.log_level": "warning",
}


def recognise(engine, path):
    with Image.open(path) as image:
        width, height = image.size
    result = engine(path)
    lines = []
    if result.boxes is not None and result.txts is not None and result.scores is not None:
        for quad, text, score in zip(result.boxes, result.txts, result.scores):
            xs = [float(point[0]) for point in quad]
            ys = [float(point[1]) for point in quad]
            lines.append({
                "text": text,
                "box": {
                    "left": min(xs) / width,
                    "top": min(ys) / height,
                    "right": max(xs) / width,
                    "bottom": max(ys) / height,
                },
                "confidence": float(score),
            })
    return {"engine": "paddle", "image": {"width": width, "height": height}, "lines": lines}


def warm_up(engine):
    """Loads every model once. rapidocr loads (and downloads) each model lazily on first use, and
    skips recognition when detection finds nothing, so each stage is forced on a blank image."""
    blank = numpy.full((48, 320, 3), 255, dtype=numpy.uint8)
    engine(blank, use_det=True, use_cls=False, use_rec=False)
    engine(blank, use_det=False, use_cls=True, use_rec=False)
    engine(blank, use_det=False, use_cls=False, use_rec=True)


def main(argv):
    if len(argv) != 2:
        sys.exit("usage: paddle_ocr.py <image> | --warmup")
    engine = RapidOCR(params=PARAMS)
    if argv[1] == "--warmup":
        warm_up(engine)
        return
    json.dump(recognise(engine, argv[1]), sys.stdout, ensure_ascii=False)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main(sys.argv)
