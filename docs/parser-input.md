# Parser input

The cashback parser in `:core` (`ws.karmanov.mycashback.core.parser`) takes one OCR pass over one screenshot as an `OcrPage` and returns cashback entries. This document defines that input so that every producer gives the parser the same numbers: the fixture tool today, and the Android and iOS OCR layers later.

## Model

```kotlin
OcrPage(imageWidth: Int, imageHeight: Int, lines: List<OcrLine>)
OcrLine(text: String, box: Box, confidence: Double, brightness: Double?)
Box(left: Double, top: Double, right: Double, bottom: Double)
```

- `imageWidth` and `imageHeight` are the screenshot size in pixels.
- `lines` come in engine output order. The parser does not rely on that order; it sorts entries geometrically.
- `text` is the recognised text exactly as the engine returned it.
- `confidence` is the engine's recognition confidence in `[0, 1]`.
- `brightness` is defined below. It is `null` when the producer cannot compute it.

## Coordinate convention

Every box is axis-aligned and normalised to `[0, 1]` relative to the image width and height.

- The origin is the top-left corner. x grows to the right and y grows down.
- A valid box has `left < right` and `top < bottom`.
- The parser does its geometry in pixel space (normalised value × image size), so horizontal and vertical distances are comparable.

### From Apple Vision

`VNRecognizedTextObservation.boundingBox` is normalised with a bottom-left origin. With `r = boundingBox`:

```
left   = r.minX
right  = r.maxX
top    = 1 - r.maxY
bottom = 1 - r.minY
```

### From PaddleOCR

PaddleOCR (through `rapidocr`) returns a quadrilateral of four pixel points `(x_i, y_i)`. Take its bounding rectangle and divide by the image size:

```
left   = min(x_i) / imageWidth
right  = max(x_i) / imageWidth
top    = min(y_i) / imageHeight
bottom = max(y_i) / imageHeight
```

## Brightness

Brightness is the contrast of the text against its own box background, in `[0, 1]`. Higher means more prominent. Defining it as contrast, not raw lightness, makes dimmed (unselected) rows the low group on both dark themes (grey text on black) and light themes (pale text on white).

For the pixels inside the line's box (the normalised box scaled to pixels, rounded outward to whole pixels and clipped to the image):

1. Compute the luminance of every pixel, with R, G and B on `0..1`: `Y = 0.2126 R + 0.7152 G + 0.0722 B`.
2. The background is the median `Y` of the box (for an even pixel count, the mean of the two middle values).
3. The text pixels are the `k = max(1, floor(n / 5))` pixels with the largest `|Y − background|`, where `n` is the number of pixels in the box.
4. `brightness` is the mean `|Y − background|` over those text pixels.

Read RGB from the decoded image converted to 8-bit sRGB: an image tagged with another profile (for example Display P3) is colour-converted to sRGB, and an untagged image is read as sRGB. Apply no further conversion (no linearisation). An empty box gives `null`.

The pixel box is `x` from `floor(left × width)` to `ceil(right × width)` (exclusive) and `y` from `floor(top × height)` to `ceil(bottom × height)` (exclusive). The fixture tool measures the box exactly as it is written to the fixture, that is after rounding to four decimals.

How the parser uses it: an entry's brightness is the mean over its lines that have a value. If any entry has none, or the page has fewer than 2 entries, every entry is selected. Otherwise the values are sorted and split at the largest gap between neighbours; there are two groups when that gap is at least `0.15` (`SelectionClassifier.MIN_GAP`) and also larger than the spread inside each group, and the low group is reported as not selected. Unselected entries are never dropped. On the real fixtures the two groups of `rows-selectable` lie 0.42–0.45 apart, while each group spreads less than 0.13.

## Sanitisation

The parser accepts any input and never throws. Before parsing it:

- returns nothing for an image with a zero or negative side;
- drops lines with blank text, a non-finite box coordinate or a non-finite confidence;
- clamps box coordinates to `[0, 1]`, then drops boxes that are inverted or empty;
- clamps confidence and brightness to `[0, 1]`, and treats a non-finite brightness as `null`;
- trims the text and collapses whitespace runs to one space.

## Fixture JSON

Fixtures live under `core/fixtures/`.

- `real/<shot>.jpg`: the screenshot.
- `real/<shot>.vision.json` and `real/<shot>.paddle.json`: generated input files, one per engine. Never edit them by hand.
- `real/<shot>.expected.json`: hand-written expected entries, shared by both engines.
- `synthetic/<case>.json`: hand-written input and expected entries in one file.

### Input

```json
{
  "engine": "vision",
  "image": {"width": 1179, "height": 2556},
  "lines": [
    {
      "text": "5% Такси",
      "box": {"left": 0.1234, "top": 0.2000, "right": 0.5000, "bottom": 0.2150},
      "confidence": 1.0000,
      "brightness": 0.6532
    }
  ]
}
```

- `engine` is `"vision"`, `"paddle"` or `"synthetic"`.
- `brightness` may be `null`.
- The fixture tool clamps engine boxes to `[0, 1]` and leaves out any line whose box, after rounding, is not valid (`left < right`, `top < bottom`).
- Generated files are deterministic so that regenerating the Vision fixtures on the same machine is byte-identical:
  - box coordinates, confidence and brightness are rounded to four decimals and always written with exactly four decimals (`1.0000`, not `1`);
  - keys appear in the order shown above;
  - lines appear in engine output order;
  - the file ends with a single trailing newline.

### Expected

```json
{
  "entries": [
    {"name": "Такси", "percent": "5", "upTo": false, "selected": true, "baseRate": false}
  ]
}
```

- `percent` is the canonical decimal string of `Percent`: `.` as the separator, no leading zeros, no trailing fractional zeros (`"1.5"`, `"1.125"`, `"100"`).
- Entries are listed in reading order.
- Vision fixtures compare `name` exactly. PaddleOCR fixtures compare names by `categoryKey`, because that model's capitalisation is unreliable.
- A synthetic fixture holds the input fields and `entries` in one object, plus an optional `description` of the layout it exercises. Its image is 1000 × 2000 px, so box values are whole pixels divided by those sides. An empty `entries` list means the page must yield nothing.

## Regenerating the real fixtures

`tools/fixtures/generate.sh [vision|paddle|all]` rewrites `real/<shot>.<engine>.json` for every `real/<shot>.jpg`. It never touches the expected files.

- `vision` needs only Xcode on macOS. It compiles `tools/fixtures/fixturegen.swift` with `swiftc` and runs `VNRecognizeTextRequest` (revision 3, accurate, `ru-RU` and `en-US`, language correction on). Regenerating on the same machine is byte-identical.
- `paddle` needs Docker, and also Xcode on macOS, because its output is annotated by the compiled `fixturegen`. It builds the image in `tools/fixtures/paddle/` (pinned `rapidocr`, `onnxruntime` and `pillow`; PP-OCRv5 Cyrillic mobile recognition), which needs network on the first build only, because the models are downloaded at build time. The container then runs with `--network none`.
- Both engines' raw output goes through `fixturegen annotate`, the single brightness implementation, to produce the final file. Intermediate files are written to `tools/fixtures/.out/`, which git ignores.
