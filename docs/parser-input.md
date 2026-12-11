# Parser input

The cashback parser in `:core` (`ws.karmanov.mycashback.core.parser`) takes one OCR pass over one screenshot as an `OcrPage`. The public entry point, `CashbackImport.entries` (see [Import pipeline](import.md)), takes the pages of all screenshots of one import and returns the final categories. This document defines that input so that every producer gives the parser the same numbers: the fixture tool, and the on-device OCR of the Android and iOS apps (see [On-device OCR](ocr.md)). It also summarises how the parser reads names and describes the fixture files.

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

There are two implementations of this definition, and they are pinned to each other:

- `fixturegen annotate` (Swift, `tools/fixtures/fixturegen.swift`) writes the committed `brightness` values of the real fixtures;
- `LineBrightness.measure(pixels, box)` in `:core` (`ws.karmanov.mycashback.core.ocr`) is the one the apps use, on both platforms. It reads pixels through `PixelSource` (`readArgb` of 8-bit sRGB, row-major), only from the box region, and returns null for an empty box. `OcrPageBuilder` calls it for every line of an on-device page.

`LineBrightnessFixtureTest` measures the [pixel samples](#pixel-samples) with `LineBrightness` and requires the committed fixture values within 0.0001, the rounding of the fixtures; the measured maximum deviation is 0.000048. The device tests then check each platform's own decoding against the fixture values (see [On-device OCR](ocr.md#brightness-and-its-tolerances)).

How the parser uses it: grouping runs once over the entries of every page of one import together, not page by page, so a screenshot that holds only dimmed rows is reported as not selected when another screenshot of the import has the selected ones. An entry's brightness is the mean over its lines that have a value. If any entry of the import has none, or the import has fewer than 2 entries, every entry is selected. Otherwise the values are sorted and split at the largest gap between neighbours; there are two groups when that gap is at least `0.15` (`SelectionClassifier.MIN_GAP`), is also larger than the spread inside each group, and the largest low value is at most half the smallest high value (`SelectionClassifier.MAX_LOW_TO_HIGH_RATIO`, 0.5). The low group is reported as not selected. Unselected entries are never dropped. The ratio condition keeps two bright rows that happen to lie `MIN_GAP` apart (for example 0.60 and 0.80, one on each page of an import) in one group: dimmed text has a fraction of the contrast of normal text, not merely less of it. On the real fixtures the two groups of `rows-selectable` lie 0.42–0.45 apart, while each group spreads less than 0.13; the dimmed rows measure 0.14–0.17 against 0.58–0.75 for the selected ones. The synthetic fixtures split at 0.26 against 0.72 (`light-theme-selection`) and 0.25 against 0.79 (`dimmed-second-page`), so every split in the fixtures satisfies the ratio.

## Sanitisation

The parser accepts any input and never throws. Before parsing it:

- returns nothing for an image with a zero or negative side;
- drops lines with blank text, a non-finite box coordinate or a non-finite confidence;
- clamps box coordinates to `[0, 1]`, then drops boxes that are inverted or empty;
- clamps confidence and brightness to `[0, 1]`, and treats a non-finite brightness as `null`;
- trims the text and collapses whitespace runs to one space.

## How names are read

A summary of the classification rules that shape a name. The KDoc of each named constant and function in `LineClassifier.kt` and `NameContinuation.kt` is the authoritative reference.

- **Generic words.** When a percentage's own text consists only of words from `GENERIC_WORDS` ("Кэшбэк 5%", "Cashback 5%", "Бонусами на 5%"), the segment is a bare percentage, and geometry pairs it with the real name beside it. Words are compared exactly by `categoryKey` word, never fuzzily: "Кэшбак 5%" and "Кэшбэк на такси 5%" stay entries.
- **Monetary limits.** A fragment matching `MONETARY_LIMIT` is removed anywhere in a name. The fragment is a keyword (`до`, `макс.`, `максимум`, `не более`) at the start of a word, an integer with optional single-space groups of three digits, a currency marker (`₽`, `руб.`, `руб`, `р.`) and an optional `в месяц`, `в мес.` or `/мес`. "Такси 5% до 3000 ₽" gives "Такси", and a line that is only a limit ("до 1 000 ₽ в месяц") is noise. The currency is required, so "до 3000", "Товары до дома" and "Такси до 5%" (an up-to rate) are untouched. Matching is case-insensitive, and word boundaries are checked with `isLetterOrDigit`, not `\b`, because Cyrillic `\b` differs between JVM and Native.
- **Conditions.** From the first whole-word `CONDITION_PHRASES` entry (`только по`, `кроме`) to the end, a name is cut: "Такси 5% только по кредитной карте" gives "Такси". A line that starts with one is a caption and is noise.
- Limits and conditions are removed after the percentage, and then the letter-count and generic-word checks run again, so "5% до 3000 ₽" is a bare percentage.
- **Short names.** Text without a percentage needs at least `MIN_CANDIDATE_LETTERS` (3) letters to be a name candidate. A two-letter text is a candidate only when its key is a dictionary alias ("ЖД", "ТВ", "Ж/Д"), so "ЖК" and "Ок" stay noise. A one- or two-letter text of Cyrillic letters starting with a lower-case one ("ки", "ты") is a word tail: it never pairs and never shapes the column layout, and it is dropped unless it ends a word hyphenated on the line above (see the line-break hyphen below).
- **Wrapped names** (`NameContinuation`). This step runs after the column layout and before pairing. It joins a name wrapped onto two or three lines: "Связь, интернет" / "и телевидение" / "5%" becomes "Связь, интернет и телевидение = 5". A fragment is a name candidate or an entry. Bare percentages and noise never join. An upper and a lower fragment join when all of these hold:
  - the lower one is directly below, with a gap of at most `MAX_CONTINUATION_GAP_SHARE` (0.5) × the larger height;
  - the heights differ by a ratio of at most `MAX_CONTINUATION_HEIGHT_RATIO` (1.25);
  - their left edges or centres differ by at most `MAX_CONTINUATION_ALIGN_SHARE` (0.5) × the larger height. An entry is measured by its whole box and also by the slice holding its name;
  - their brightness differs by at most `MAX_CONTINUATION_BRIGHTNESS_DIFF` (0.10) when both have one;
  - both are in the same column region;
  - the first word of the lower line would not have fitted on the upper line: the lower line is not wider than the upper line plus that word (the lower line is measured by its extracted name alone, estimated from its share of the line's characters, so a percentage or a removed limit or condition — "5% и ТВ", "интернет до 3000 ₽" — neither widens it nor counts as its first word; the upper line is measured by all of its text, since a wrap comes after all of it, or by the slice holding an entry's name when the lower line aligns only with that slice and not with the whole box). A wrap only happens when the next word does not fit, so this keeps a subtitle under a list row ("2% Все покупки" / "По кредитной карте") out of the name.

  A chain has at most `MAX_CONTINUATION_LINES` (3) lines and no two of its lines own different percentages: a line owns a percentage when it is a one-line entry, or a name on the same row as a bare percentage of its region. Two such lines are separate rows set tightly ("Такси 5%" / "Аптеки 3%"), not one wrapped name. When several lower fragments qualify, the smallest gap wins, then the smallest alignment offset. The joined name is the extracted names top to bottom, separated by one space. The percentage and the up-to flag come from the percentage-bearing line, wherever it is in the chain.
- **Line-break hyphen.** When the name part of the upper line ends with a hyphen (`LINE_BREAK_HYPHENS`) right after a letter ("Развле-", "5% Развле-", "Развле- 5%"), the next fragment joins with no space: "Развле-" / "чения" gives "Развлечения". A hyphen can also be a compound name's own one, where the line breaker wrapped the name: then the hyphen is kept when only the hyphenated spelling is a known category ("Онлайн-" / "кинотеатры" gives "Онлайн-кинотеатры", and "Фитнес-" / "клубы" gives "Фитнес-клубы"). When neither spelling is known, the hyphen is dropped. A word tail joins only here, under a fragment that ends with such a hyphen: "Апте-" / "ки" gives "Аптеки". A dash after a space ("Кафе -" / "бар") is a separator, and the fragments join with a space.

## Fixture JSON

Fixtures live under `core/fixtures/`.

- `real/<shot>.jpg`: the screenshot.
- `real/<shot>.vision.json` and `real/<shot>.paddle.json`: generated input files, one per engine. Never edit them by hand.
- `real/<shot>.expected.json`: hand-written expected entries, shared by both engines.
- `real/<shot>.import.json`: hand-written expected output of `CashbackImport.entries` for the shot, shared by both engines and by the on-device OCR tests (see [Real import expectations](#real-import-expectations)).
- `real/<shot>.pixels.json`: generated brightness pixel samples, the decoded pixels some lines of the engine fixtures were measured on (see [Pixel samples](#pixel-samples)). Never edit them by hand.
- `synthetic/<case>.json`: hand-written input and expected entries in one file.
- `imports/<case>.json`: a hand-written import of one or more synthetic pages with the expected output of `CashbackImport.entries`.

`:core:generateTestFixtures` embeds every `core/fixtures/**/*.json` into the common tests, so a new file in any of these directories is picked up without any build change. `FixtureFormatTest` tells the kinds apart by their suffix: `.import.json` and `.pixels.json` files are validated as their own kinds, not parsed as parser input.

`:shared:generateTestFixtures` embeds, for the end-to-end and device tests of `:shared`, the text of `real/*.vision.json`, `real/*.paddle.json` and `real/*.import.json` in `EmbeddedFixtures.files`, and the bytes of `real/*.jpg` in `EmbeddedFixtures.binaries` (base64 in the generated source, decoded on first access). `GenerateTestFixtures` takes the binary files through its optional `binaryFixtures` collection; a file may not be embedded both ways. `:shared` does not embed the `.expected.json` and `.pixels.json` files, which it never reads.

`:androidApp:syncOcrTestFixtures` copies `real/*.{jpg,import.json,paddle.json,vision.json,pixels.json}` into the `real/` assets of the Android test APK, for the device tests.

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

### Import fixtures

```json
{
  "description": "A misread base-rate line maps tolerantly to base_rate; an unknown name keeps its own text.",
  "pages": [
    {
      "engine": "synthetic",
      "image": {"width": 1000, "height": 2000},
      "lines": [
        {"text": "Все покупкки 1%", "box": {"left": 0.04, "top": 0.07, "right": 0.5, "bottom": 0.085}, "confidence": 0.93, "brightness": 0.8},
        {"text": "4% Лунные прогулки", "box": {"left": 0.04, "top": 0.12, "right": 0.5, "bottom": 0.135}, "confidence": 0.99, "brightness": 0.8}
      ]
    }
  ],
  "entries": [
    {"categoryId": "base_rate", "displayName": "Всё остальное", "recognizedName": "Все покупкки", "percent": "1", "upTo": false, "selected": true, "baseRate": true, "match": "TOLERANT"},
    {"categoryId": null, "displayName": "Лунные прогулки", "recognizedName": "Лунные прогулки", "percent": "4", "upTo": false, "selected": true, "baseRate": false, "match": "UNKNOWN"}
  ]
}
```

- `description` says which import-level behaviour the case exercises.
- `pages` are input objects in the synthetic format above, in import order, with their `lines` but without `entries`.
- `entries` are the expected `ImportedEntry` values in output order, every field except `key` (see [Import pipeline](import.md#importedentry)):
  - `categoryId` is a dictionary id, or `null` for an unknown name;
  - `match` is `"EXACT"`, `"TOLERANT"` or `"UNKNOWN"`, and it is `"UNKNOWN"` exactly when `categoryId` is `null`;
  - `percent` is the canonical decimal string.
- `FixtureFormatTest` checks that every import fixture parses, that its pages carry no `entries`, that every page box is valid and that every `match` is a known kind that is `"UNKNOWN"` exactly when `categoryId` is `null`. `ImportFixturesTest` runs each one through `CashbackImport.entries` and compares the whole list.

### Real import expectations

```json
{
  "entries": [
    {"categoryId": "hotels", "key": null, "percent": "5", "upTo": false, "selected": true, "baseRate": false, "match": "EXACT"},
    {"categoryId": null, "key": "туту отели", "percent": "20", "upTo": false, "selected": false, "baseRate": false, "match": "UNKNOWN"}
  ]
}
```

- `entries` are the expected `ImportedEntry` values of the real shot imported on its own, in output order. Both engines must produce them, and so must the on-device engines (Android PaddleOCR, iOS Vision).
- A known category is identified by `categoryId` alone and has `"key": null`, because the recognised text differs between engines. An unknown one has `"categoryId": null` and is identified by its comparison `key` (`categoryKey` of the recognised name).
- `match` is a `MatchKind` name, `"UNKNOWN"` exactly when `categoryId` is `null`; `baseRate` is true exactly for `base_rate`; `percent` is the canonical decimal string.
- `FixtureFormatTest` checks these rules and that every `categoryId` is in the dictionary. `RealImportTest` (`:core`) compares the whole list for both engines; display names stay in that test. `assertMatchesRealImport` in `:shared` commonTest makes the same comparison for the device tests: every expected entry present, none extra, in order.

### Pixel samples

```json
{
  "samples": [
    {
      "engine": "vision",
      "line": 0,
      "text": "5% Связь, Интернет и ТВ",
      "box": {"left": 0.1577, "top": 0.0922, "right": 0.5876, "bottom": 0.1499},
      "image": {"width": 1280, "height": 930},
      "crop": {"left": 201, "top": 85, "width": 552, "height": 55},
      "rgb": "EhISEhIS…"
    }
  ]
}
```

A `<shot>.pixels.json` lets the common tests check `LineBrightness` against the exact pixels the fixture tool measured, without decoding a JPEG (decoders differ between platforms). `fixturegen pixels` writes it from the committed `<shot>.vision.json` and `<shot>.paddle.json`:

- It decodes `<shot>.jpg` exactly as `annotate` does (drawn into an sRGB RGBA8 context).
- For each engine it samples the first line, the last line and the dimmest line of that engine's fixture, skipping repeats. The first and last lines of every fixture are bright, so the dimmest line adds the dimmed rows. The three screenshots give 16 samples: 6 for `rows-dark`, 6 for `rows-selectable` (including its dimmed rows, 0.16 and 0.14) and 4 for `tiles-2col`.
- Each sample holds the `engine`, the `line` index in that fixture, its `text`, the `box` as committed, the `image` size, the `crop` (the floor/ceil pixel rect of the box, clipped, as `left`, `top`, `width` and `height`), and `rgb`: the crop's bytes, three per pixel, row-major, base64.

`FixtureFormatTest` checks that each crop is the pixel rect of its box and that `rgb` holds exactly `3 × width × height` bytes. `LineBrightnessFixtureTest` serves each crop at its origin inside an image of the original size and compares `LineBrightness.measure` of the committed box with the line's committed `brightness`.

## Regenerating the real fixtures

`tools/fixtures/generate.sh [vision|paddle|all|pixels]` rewrites `real/<shot>.<engine>.json` for every `real/<shot>.jpg`, and then, in every mode, `real/<shot>.pixels.json` from the committed engine fixtures. It never touches the expected files (`.expected.json`, `.import.json`).

- `vision` needs only Xcode on macOS. It compiles `tools/fixtures/fixturegen.swift` with `swiftc` and runs `VNRecognizeTextRequest` (revision 3, accurate, `ru-RU` and `en-US`, language correction on). Regenerating on the same machine is byte-identical. The iOS app runs the same request with language correction off; see [On-device OCR](ocr.md#engines-and-settings).
- `paddle` needs Docker, and also Xcode on macOS, because its output is annotated by the compiled `fixturegen`. It builds the image in `tools/fixtures/paddle/` (pinned `rapidocr`, `onnxruntime` and `pillow`; the PP-OCRv6 small detector and PP-OCRv5 Cyrillic mobile recognition, the same model files the Android app bundles), which needs network on the first build only, because the models are downloaded at build time. The container then runs with `--network none`.
- `pixels` needs only Xcode. It rewrites the pixel samples alone, from the engine fixtures already committed.
- Both engines' raw output goes through `fixturegen annotate`, the fixture tool's brightness implementation, to produce the final file. Intermediate files are written to `tools/fixtures/.out/`, which git ignores.
