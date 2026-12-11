# On-device OCR

The import reads the text of each picked screenshot on the device: Apple Vision on iOS, and PaddleOCR models through ONNX Runtime on Android. Both produce one `OcrPage` per screenshot, as [Parser input](parser-input.md) defines, and the common `ImportSession` (see [App screens](ui.md#screenshot-import)) passes the pages to `CashbackImport.entries`. Nothing goes over the network, and no permission is requested on either platform.

## Engines and settings

| | iOS | Android |
|---|---|---|
| Engine | Apple Vision, `VNRecognizeTextRequest` | PaddleOCR models run by ONNX Runtime 1.28.0 (`com.microsoft.onnxruntime:onnxruntime-android`) |
| Settings | revision 3, `.accurate`, languages `["ru-RU", "en-US"]`, `usesLanguageCorrection = false` | detection `PP-OCRv6_det_small`, recognition `cyrillic_PP-OCRv5_rec_mobile`, no orientation classifier |
| Code | `shared/src/iosMain/.../ui/importing/ios/` (`ImageDecoding`, `CgImagePixels`, `VisionRecognizer`, `PhotoPicker`, `IosScreenshotSource`) | `androidApp/src/main/kotlin/ws/karmanov/mycashback/ocr/` (`ImageDecoding`, `BitmapPixels`, `ImageResize`, `PaddleDetector`, `DbPostProcess`, `PaddleRecognizer`, `CtcDecoder`, `PaddleOcrEngine`, `AndroidScreenshotSource`, `ActivityPickerBridge`, `MemoryPressure`) |
| Picker | `PHPickerViewController`, images only, `selectionLimit = 10`; no photo-library access, so no `Info.plist` usage key | `PickMultipleVisualMedia(10)` (the system Photo Picker; on API 26–29 its Google Play services backport, or `ACTION_OPEN_DOCUMENT` without it) |
| Linked | the system frameworks Vision, PhotosUI, ImageIO and CoreGraphics | `libonnxruntime.so` and `libonnxruntime4j_jni.so` for `arm64-v8a` and `armeabi-v7a` (debug adds `x86_64`) |

Language correction stays off. It was measured on the iOS simulator over the three real screenshots: off reaches every expected entry (5, 4 and 10); on reaches them on `tiles-2col` and `rows-selectable`, but on `rows-dark` it reads the telecom line so that it matches `TOLERANT` instead of `EXACT`. Times are the same within noise (0.7–1.0 s either way). The fixture tool (`fixturegen vision`) keeps language correction on, as it did when the committed Vision fixtures were made; the device test compares the app's own output with the expected entries, not with the fixture lines.

The shared building blocks are in `:core`, package `ws.karmanov.mycashback.core.ocr`, so both platforms measure and assemble lines the same way:

- `PixelSource`: `width`, `height` and `readArgb(left, top, width, height, into)`, 8-bit sRGB, row-major. A platform only supplies pixels (`BitmapPixels` over an Android `Bitmap`, `CgImagePixels` over an sRGB RGBA8 buffer).
- `LineBrightness.measure(pixels, box)`: the brightness of [Parser input](parser-input.md#brightness). It reads only the box region.
- `VerticalTiling`: the tiles of a tall image (below).
- `OcrPageBuilder.build(imageWidth, imageHeight, lines, pixels)`: turns engine lines in original-image pixels (`EngineLine` with a `PixelRect`; a quad becomes its bounding rectangle through `PixelRect.boundingQuad`) into an `OcrPage`: boxes normalised to a top-left origin and clamped to `[0, 1]`, invalid boxes dropped, confidence clamped, brightness measured on the decoded pixels, and the size of the upright original.

## The Android models

The reference pipeline is the one that produced the committed `paddle` fixtures: `rapidocr==3.10.1` with `onnxruntime` 1.32.0, in the `my-cashback-fixtures-paddle` image built from `tools/fixtures/paddle/`. The models it uses were identified by inspecting that image, and the app bundles the same files.

| File | rapidocr key | URL | SHA-256 | Size (bytes) | Licence |
|---|---|---|---|---|---|
| `PP-OCRv6_det_small.onnx` | `multi_PP-OCRv6_det_small` (`Det.ocr_version: PP-OCRv6`, `model_type: small`) | `https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv6/det/PP-OCRv6_det_small.onnx` | `090f04abcd9d9a7498bc4ebf677e4cb9bdce1fe4197ddb7e529f1ef44e1ff94f` | 9,929,594 | Apache-2.0 |
| `cyrillic_PP-OCRv5_rec_mobile.onnx` | `LangRec.CYRILLIC` | `https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv5/rec/cyrillic_PP-OCRv5_rec_mobile.onnx` | `90f761b4bfcce0c8c561c0cb5c887b0971d3ec01c32164bdf7374a35b0982711` | 8,074,092 | Apache-2.0 |

- The recognition model carries its character list in its metadata (`character`): 850 characters, plus the CTC blank and a space, give its 852 classes. No dictionary file is needed. rapidocr also ships a distinct `eslav_PP-OCRv5_rec_mobile` (East Slavic) model; neither the reference nor the app uses it.
- The orientation classifier of the reference (`ch_ppocr_mobile_v2.0_cls_mobile.onnx`, SHA-256 `e47acedf663230f8863ff1ab0e64dd2d82b838fceb5957146dab185a89d6215c`, `use_cls: true`, threshold 0.9) is not bundled, because screenshots are upright. See [The no-classifier check](#the-no-classifier-check).
- The fallback detector, `ch_PP-OCRv5_det_mobile`, was not needed: ONNX Runtime 1.28.0 for Android loads and runs the v6 detector (IR 10, opsets 11 and 14).

### How the files enter the repository

1. `tools/models/fetch-paddle-models.sh` downloads both files once from the pinned URLs into `androidApp/src/main/assets/ocr/` and checks each one against `androidApp/ocr-models.lock`. It is a developer tool; the downloaded files are committed.
2. `androidApp/ocr-models.lock` lists each file as a `[file name]` section with `url`, `sha256`, `size` and `license`. Every key is required.
3. `:androidApp:verifyOcrModels` runs before every build (`preBuild` depends on it). It checks the size and SHA-256 of every locked file, offline, and fails on a missing file, a mismatch, or an `.onnx` file in `assets/ocr/` that the lock does not list. The build never downloads anything. The parser and the check are plain Kotlin in `buildSrc/src/main/kotlin/OcrModelLock.kt`, tested by `OcrModelLockTest` (`./gradlew -p buildSrc test`).
4. `androidResources { noCompress += "onnx" }` keeps the models stored in the APK, so `AssetOcrModels` memory-maps them from the APK instead of inflating a copy.

To change a model, update its section of the lock, run the fetch script, re-run the device tests (below) and commit the lock and the file together.

### ONNX Runtime version

The plan pinned 1.32.0, the reference's version. The app uses **1.28.0** instead. From 1.29.0 on, the Android AAR ships Microsoft 1DS telemetry: the `ai.onnxruntime.TelemetryInitializer` content provider, started at app launch, creates an HTTP client that reads `android_id` and watches the network and battery state; the native library posts to `https://mobile.events.data.microsoft.com/OneCollector/1.0`; and the AAR adds the `INTERNET` and `ACCESS_NETWORK_STATE` permissions. 1.28.0 is the newest release without any of it. Parity with the reference is checked end to end by the device tests against the unchanged expected entries.

`:androidApp:verifyManifestPermissions` (part of `:androidApp:check`) fails when the merged release manifest has any `<uses-permission>` (including `uses-permission-sdk-23`), so a version bump that brings the telemetry back fails the build. The app manifest also removes `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which androidx.core adds; its only user in the APK is Compose's `DOCK_EVENT` receiver, a system broadcast delivered without it.

Licences: see [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md). The full texts ship in the APK as the asset `licenses/third_party_notices.txt`.

## The no-classifier check

`tools/fixtures/paddle/no_cls_check.py` runs the reference with `use_cls=False` on the three real screenshots inside the existing image, with no network:

```sh
docker run --rm --network none \
  -v "$PWD/core/fixtures/real:/img:ro" -v "$PWD/tools/fixtures/paddle:/tools:ro" \
  --entrypoint python my-cashback-fixtures-paddle /tools/no_cls_check.py /img
```

Run it from the repository root; `tools/fixtures/generate.sh paddle` builds the image.

It diffs the lines against the committed `paddle` fixtures and exits 1 when they differ. Result (rapidocr 3.10.1, onnxruntime 1.32.0): `use_cls=False` gives the same lines on all three screenshots (`rows-dark` 5 lines, `rows-selectable` 18, `tiles-2col` 7), with the same text and order, and boxes and confidences equal at four decimals (maximum deviation 0.000050, which is rounding). `use_cls=True` matches too. The models in the image have the lock's SHA-256s.

## Pre- and post-processing

### Decoding and its limits

Both platforms decode to 8-bit sRGB with the orientation applied, keep the decoded image within **8.4 MP** (`ImageDecoding.MAX_PIXELS = 8_400_000`), and report the size of the upright original, so the page's normalised boxes do not depend on the decode scale. A 1300 × 6000 image decodes at full size.

- **Android** (`ImageDecoding.kt`): the stream is read from the `ContentResolver`, nothing is copied to app storage. The orientation comes from the platform `android.media.ExifInterface(InputStream)` (API 24+), read through `FullReadInputStream`: API 26's `ExifInterface` checks the format with one 5000-byte read and silently drops the EXIF data when a pipe-backed stream returns less. `BitmapFactory` decodes with `inPreferredColorSpace = SRGB`, `ARGB_8888` and the power-of-two `inSampleSize` that keeps the result within 8.4 MP, and the EXIF rotation or flip is applied with a `Matrix`. A decode failure is `IMAGE_UNREADABLE`.
- **iOS** (`ImageDecoding.kt`): `CGImageSourceCreateThumbnailAtIndex` with `CreateThumbnailWithTransform` (applies the orientation), `CreateThumbnailFromImageAlways` (never the embedded EXIF thumbnail) and `ThumbnailMaxPixelSize` set to the longest side, reduced (by a binary search, so an extremely narrow image costs a few dozen steps) to the largest side at which the image fits 8.4 MP. The image is drawn into an sRGB RGBA8 context exactly as `fixturegen` does. The original size comes from `PixelWidth`/`PixelHeight`, swapped for orientations 5–8. Noise, an empty file or a JPEG start marker followed by noise are `IMAGE_UNREADABLE`; ImageIO decodes a truncated JPEG as a complete, partly grey image, so truncation is not detected.

### Tiling

`VerticalTiling.plan(width, height)` keeps the whole image as one tile while `height ≤ 2.5 × width` (every ordinary phone screenshot). A taller image, such as a long scrolling capture, is split into tiles `2 × width` high that overlap by `0.25 × width`. A plan has at most 32 tiles (`MAX_TILES`): an implausibly narrow image (1 × 8,400,000 would give millions) is tiled as if it were `ceil(height / 32)` pixels wide, and the detector shrinks each taller tile. Each tile owns its band up to the middle of each overlap, and `owns(tile, rect)` keeps a line only in the tile that owns its vertical centre: a line in an overlap is reported once, and a line cut by one tile's edge is taken from the neighbour that holds it whole. Both engines recognise tile by tile and map the boxes back to the original pixels.

### Android pipeline (mirrors rapidocr 3.10.1)

- **Detection** (`PaddleDetector`, `DbPostProcess`): each tile is resized as the reference resizes a whole image: the longest side at most 2000, the shortest at least 30, then the shortest side enlarged to 736 (the input's longest side at most 3200, which bounds a wide image such as a panorama and never touches a screenshot tile), each side rounded to a multiple of 32 (half to even, as Python rounds). The resize is a pure-Kotlin port of `cv2.resize` `INTER_LINEAR` (`ImageResize.kt`), rounded back to 8 bits. An image over 2000 px is resized once from the original, where rapidocr resizes twice. The input is BGR, `(x / 255 − 0.5) / 0.5`, NCHW. DB post-processing: threshold 0.3, a 2×2 dilation, connected components to axis-aligned boxes, mean probability ≥ 0.5 (`box_thresh`), unclip ratio 1.6 (distance = area × 1.6 / perimeter), minimum side 3 before and 5 after the unclip, at most 1000 candidates. Boxes are sorted in rapidocr's reading order (top to bottom; tops within 10 px are one line, left to right) and kept by tile ownership.
- **Recognition** (`PaddleRecognizer`, `CtcDecoder`): crops are axis-aligned; a crop at least 1.5 times taller than wide is turned 90° counter-clockwise, as the reference's `get_rotate_crop_image` does. Crops are sorted by aspect ratio into batches of 6. Each is 48 px high, resized to `min(batch width, ceil(48 × ratio))` and zero-padded on the right to the batch width `48 × max(320 / 48, max ratio in the batch)`, BGR, normalised like detection. Greedy CTC decoding uses the metadata character list (blank at 0, a space appended); the confidence is the mean probability of the kept characters, and lines under 0.5 (`text_score`) or empty are dropped.
- **Assembly**: lines keep the detector order and go through `OcrPageBuilder`, with brightness measured on `BitmapPixels`.
- **Engine** (`PaddleOcrEngine`): the two ONNX sessions are created lazily on the first `recognise`, under a `Mutex`, and reused; recognitions run one at a time. Each model is memory-mapped from the APK (`AssetOcrModels`), and the CPU arena is off because input sizes change with every image. It runs on `Dispatchers.Default`, checks for cancellation between tiles and batches, and terminates a running model call through `RunOptions.setTerminate(true)`; a terminated run is a cancellation, not a failure. Any other ONNX Runtime exception is `RECOGNITION_FAILED`. `release()` closes the sessions, deferred while a recognition runs (`isLoaded` and `activeRecognitions` are exposed read-only for the tests).
- **Memory pressure**: `MyCashbackApplication.onTrimMemory(level)` releases the sessions when `MemoryPressure.shouldRelease(level)` is true (`TRIM_MEMORY_RUNNING_LOW`, `TRIM_MEMORY_RUNNING_CRITICAL` and every level from `TRIM_MEMORY_BACKGROUND` up; not `RUNNING_MODERATE` or `UI_HIDDEN`), and `onLowMemory()` always does. The next recognition loads them again.

### iOS pipeline

`VisionRecognizer` crops each tile as a `CGImage`, runs the request on a global queue inside `suspendCancellableCoroutine` and calls `request.cancel()` on cancellation; a cancelled run drops the late result and does not start the next tile. Vision's boxes (normalised, bottom-left origin, per tile) are converted to original pixels and go through `OcrPageBuilder` with `CgImagePixels`. Lines keep Vision's order within a tile, tiles top to bottom. A Vision error is `RECOGNITION_FAILED`.

`IosScreenshotSource` loads a picked `NSItemProvider` with `loadDataRepresentation` for `public.image` into memory (no file copy) and cancels the load's `NSProgress` when the import is cancelled.

## Brightness and its tolerances

Brightness follows [Parser input](parser-input.md#brightness) exactly, through the one `LineBrightness` in `:core`. Three checks pin it, each with its own tolerance:

| Check | Pixels | Tolerance | Measured |
|---|---|---|---|
| `LineBrightnessFixtureTest` (`:core`, every target in `allTests`) | the exact crops `fixturegen` measured, from `<shot>.pixels.json` | 0.0001 (the fixture values are rounded to four decimals) | 0.000048 over 16 samples (printed by the test) |
| `PaddleBrightnessTest` (Android device) | `BitmapFactory` decoding of the screenshots, boxes of both engines' fixtures | 0.02 (a different JPEG decoder from the fixture tool) | 0.00027 over 61 lines |
| the same test, on the `.pixels.json` crops through `BitmapPixels` | the exact fixture bytes | 0.0001 | 0.000048 over 16 samples |
| `VisionBrightnessTest` (iOS simulator) | the app's own ImageIO decoding and `CgImagePixels`, boxes of both engines' fixtures | 0.001 | 0.00005 over 61 lines |

A deviation in the same-pixel check is a formula error; one only in a decoding check is a decoder difference.

## Accuracy and timing

All three real screenshots give exactly their expected entries (`core/fixtures/real/<shot>.import.json`) on both platforms. **No expected entry is unreached**, and the parser was not changed for on-device OCR.

| Screenshot | Expected entries | Android lines (reference) | Android time, API 26 emulator | iOS lines | iOS time, iPhone 17 simulator |
|---|---|---|---|---|---|
| `rows-dark` (1280 × 930) | 5 | 5 (5) | 450 ms with session creation, 370 ms warm | 5 | 1.0–1.3 s (the first request loads Vision's model) |
| `rows-selectable` (797 × 1280) | 10 | 18 (18) | 487 ms, 479 ms warm | 18 (the macOS fixture has 19) | 0.8 s |
| `tiles-2col` (874 × 1280) | 4 | 7 (7) | 384 ms, 367 ms warm | 7 | 0.7–1.0 s |

Other measurements:

- **Orientation:** a copy stored turned 90° and tagged with its EXIF orientation gives the same entries (Android 524 ms, `ROTATE_270`; iOS 0.8 s, orientation 8, decoded upright at 797 × 1280).
- **A tall image:** `rows-selectable` stacked 5 times (797 × 6400) gives 90 lines for 18 × 5 and the same import as the single screenshot, with no out-of-memory error. Android: 2.5 s, 20 model runs, every line matching the single run at IoU ≥ 0.7 (minimum 0.852); 9 lines differ only in letter case ("ОтелИ" for "Отели"), because each tile gives the detector other context, and the parser ignores case. iOS: 3.9 s, minimum IoU 0.737; every line with a percent reads the same as in the single run, and the 16 that differ are decorations (the "premium" badge, the tutu logo, a trailing dash).
- **Cancellation:** Android returns 4 ms after the first model run and starts no other; iOS returns at 341 ms when cancelled 300 ms into the stacked run.

No screenshot takes over 10 s on either platform; the slowest case, the 797 × 6400 stack, takes 2.5 s on Android and 3.9 s on iOS. The emulator runs the arm64 image on an Apple silicon host, and no physical device has been measured.

## APK size

| | Before stage 5 | After |
|---|---|---|
| Debug APK | 14,324,257 bytes | 116,369,362 bytes |
| Release APK (unsigned) | 10,054,750 bytes | 77,364,394 bytes |

Native libraries are stored uncompressed (the AGP default for minSdk ≥ 23). Per ABI, as `libonnxruntime.so` + `libonnxruntime4j_jni.so` + `libandroidx.graphics.path.so`:

| ABI | In | Bytes |
|---|---|---|
| `arm64-v8a` | debug and release | 28,637,280 + 111,648 + 9,952 = 28,758,880 |
| `armeabi-v7a` | debug and release | 20,388,560 + 81,584 + 7,224 = 20,477,368 |
| `x86_64` | debug only (`buildTypes.debug` adds it for emulators) | 34,640,104 + 100,016 + 10,104 = 34,750,224 |

Both APKs also store the two models in `assets/ocr/`: 9,929,594 + 8,074,092 = 18,003,686 bytes. An app bundle split by ABI would ship one set of libraries per device; the project builds APKs only.

## Running the OCR tests

| What | Command | Where |
|---|---|---|
| Shared building blocks and the same-pixel brightness | `./gradlew :core:allTests` (part of `allTests`) | JVM and iOS simulator |
| Android JVM tests: DB post-processing, CTC, decoding math, preprocessing, memory pressure | `./gradlew :androidApp:testDebugUnitTest` | host |
| Lock-file and manifest parsers | `./gradlew -p buildSrc test` | host |
| Model checksums and manifest permissions | `./gradlew :androidApp:verifyOcrModels :androidApp:check` | host |
| Android device tests | `tools/android/connected-api26.sh` | API 26 emulator |
| iOS Vision tests | `./gradlew :shared:iosSimulatorArm64Test --tests '*Vision*'` (part of `allTests`) | booted iOS simulator |
| Reference without the classifier | the `docker run` above | Docker |

### Android device tests

`tools/android/connected-api26.sh` runs `:androidApp:connectedDebugAndroidTest` on the minimum API level only:

1. It finds the AVD stored in `~/.android/avd/Medium_Phone_2.avd`. Its registered name, which `emulator -avd` takes, is not the directory name (on the development machine it is `Medium_Phone`, registered by `Medium_Phone.ini`), so the script looks for the `*.ini` whose `path=` ends in `/Medium_Phone_2.avd`. `API26_AVD=<name>` overrides the lookup. The `Medium_Phone.avd` directory is a different AVD on API 36.1 and is never used.
2. It boots that AVD headless (`-no-window -no-audio -no-snapshot-save`), waits for the device and for `sys.boot_completed`.
3. It asserts that `ro.build.version.sdk` on that serial is exactly `26`, and fails without running anything otherwise.
4. It runs the tests with `ANDROID_SERIAL` set to that serial, so no other running emulator is used, and shuts down an emulator it started.

On another machine, create an equivalent AVD and pass its name:

```sh
sdkmanager "system-images;android-26;google_apis;arm64-v8a"
avdmanager create avd -n my_cashback_api26 -k "system-images;android-26;google_apis;arm64-v8a" -d medium_phone
API26_AVD=my_cashback_api26 tools/android/connected-api26.sh
```

Use the `x86_64` image of the same API level on an Intel host.

The OCR device tests are in `androidApp/src/androidTest/kotlin/ws/karmanov/mycashback/ocr/`. `:androidApp:syncOcrTestFixtures` copies `core/fixtures/real/*.{jpg,import.json,paddle.json,vision.json,pixels.json}` into the test APK's `real/` assets.

- `PaddleImportTest`: each real screenshot through the real engine and `CashbackImport.entries`, compared in full with its `.import.json`, with the time logged; the EXIF-rotated copy; the 5× stack; `rows-selectable` scaled ×3 (2391 × 3840, over the 8.4 MP limit, so decoded at half size), whose boxes map back onto the single run's at IoU ≥ 0.7 and whose entries match; random bytes (`IMAGE_UNREADABLE`); a corrupt detector, a corrupt recogniser and a recogniser without the character list (`RECOGNITION_FAILED`, no sessions kept); cancellation.
- `PaddleEngineTest`: lazy creation, reuse, release and recreation of the sessions.
- `PaddleBrightnessTest`: the brightness checks above.
- `ImageDecodingDeviceTest`: all 8 EXIF orientations and the sampling of a 12 MP image.
- `MemoryReleaseTest`: memory notifications through the real application wiring, including a release requested during a recognition of the stacked image, which takes effect only when it ends.
- `PickerBridgeTest`: a result delivered to a launcher re-registered after Activity recreation; a result reaching a restarted process handed to the inbox (an empty one dropped); the late result of a pick its caller cancelled dropped; a second pick giving up the first; a cancelled pick; and `MainActivity` attaching and detaching.
- `AndroidImportFlowTest`: the Compose UI from "Добавить" → "Из скриншотов" through progress to the confirmation, with the picker stubbed to return a content URI served by `TestScreenshotProvider` (a provider in the test APK's own process), and no files left in the app's files and cache directories.

### iOS Vision tests

`VisionImportTest`, `VisionBrightnessTest` and `ImageDecodingTest` (`shared/src/iosTest/.../ui/importing/ios/`) read the screenshots embedded in `EmbeddedFixtures.binaries`. Besides the real screenshots, `VisionImportTest` covers the orientation-tagged copy, the 5× stack, `rows-selectable` scaled ×3 past the 8.4 MP limit (boxes mapped back at IoU ≥ 0.7, the same entries), garbage bytes, and cancellation, which must stop in under half the time of a full run of the stack. Vision on the simulator needs a booted device: in a process started with `simctl spawn --standalone`, which is how the Kotlin Gradle plugin runs simulator tests by default, every Vision request succeeds with zero results. `:shared` therefore sets `standalone = false` on its simulator test task, boots the `iosSimulatorDevice` ("iPhone 17" unless `-PiosSimulatorDevice` says otherwise) with `simctl bootstatus -b` first, and shuts it down afterwards (`shutdownTestSimulator`) unless it was already running. `:core` and `:data` keep the standalone default.

The picker UIs themselves run out of process and are not automated; they are checked by hand.
