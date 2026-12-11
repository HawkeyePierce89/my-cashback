# On-device OCR and screenshot import (stage 5)

## Overview

The user taps "Добавить" → "Из скриншотов", picks up to 10 screenshots in the system photo picker, and sees "Распознаём скриншот i из N" with a cancel button while the text is recognised on the device. The import confirmation screen then opens with the recognised categories. iOS uses Apple Vision. Android uses PaddleOCR models through ONNX Runtime, bundled in the APK. Nothing goes over the network and no permission is requested.

The stage also fixes the ten defects carried over from the stage 4 acceptance review.

Decisions made in this plan:

- **Maximum screenshot count: 10** (`MAX_SCREENSHOTS`). It is checked in common code after every picker result. A larger selection is rejected as a whole before anything is decoded. A dialog explains the limit and offers "Выбрать снова" and "Отмена".
- **Android models, identified from the pinned reference (`rapidocr==3.10.1`, inspected in the built `my-cashback-fixtures-paddle` image):**
  - Detection: `PP-OCRv6_det_small.onnx` (rapidocr key `multi_PP-OCRv6_det_small`, `Det.ocr_version: PP-OCRv6`, `model_type: small`). SHA-256 `090f04abcd9d9a7498bc4ebf677e4cb9bdce1fe4197ddb7e529f1ef44e1ff94f`, 9,929,594 bytes, URL `https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0/onnx/PP-OCRv6/det/PP-OCRv6_det_small.onnx`.
  - Recognition: `cyrillic_PP-OCRv5_rec_mobile.onnx` (`LangRec.CYRILLIC`). SHA-256 `90f761b4bfcce0c8c561c0cb5c887b0971d3ec01c32164bdf7374a35b0982711`, 8,074,092 bytes, `.../v3.10.0/onnx/PP-OCRv5/rec/cyrillic_PP-OCRv5_rec_mobile.onnx`. Its character list is embedded in the model metadata (`character`), so no separate dictionary file is needed. Note: rapidocr also ships a distinct `eslav_PP-OCRv5_rec_mobile` (East Slavic) model. The reference does not use it, and neither does the app.
  - Orientation classifier: `ch_ppocr_mobile_v2.0_cls_mobile.onnx` (`Cls.ocr_version: PP-OCRv4`, `use_cls: true`, threshold 0.9). SHA-256 `e47acedf663230f8863ff1ab0e64dd2d82b838fceb5957146dab185a89d6215c`.
- **What the app bundles:** the reference detector (PP-OCRv6 small) and the reference recognition model. The orientation classifier is **omitted**, because screenshots are upright. This is checked by re-running the reference with `use_cls=False` and comparing its output with the committed `paddle` fixtures, and then validated end to end by the Android device test against the unchanged expected entries. The PP-OCRv5 mobile detector (`ch_PP-OCRv5_det_mobile`, SHA-256 `4d97c44a…ae78ae`) is used only if ONNX Runtime for Android cannot load the v6 model (an unsupported operator); that switch must then be recorded with its reason.
- **Model files:**
  - They are committed to git under `androidApp/src/main/assets/ocr/`.
  - `tools/models/fetch-paddle-models.sh` fetches them once from the pinned URLs and verifies them against `androidApp/ocr-models.lock`, which records the name, URL, SHA-256, size and licence of each file.
  - The Gradle task `:androidApp:verifyOcrModels`, wired into `preBuild`, checks the checksums offline. The build never downloads anything.
- **iOS Vision settings:** `VNRecognizeTextRequest` revision 3, `.accurate`, `["ru-RU", "en-US"]`, `usesLanguageCorrection = false`. Correction is switched on only if the simulator test shows that "off" misses an expected entry and "on" reaches it; the measurement is recorded either way.
- **Duplicates on the confirmation screen (carried-over item 3):** duplicates are marked, not blocked. Among the checked rows with the same category identity, the row the store will keep is the one with the higher percent, or the first one on a tie (the `saveImport` rule). Every other row of the group shows "Повтор: сохранится {percent} из другой строки".
- **Parser and dictionary:** no changes are planned. If the Android device test cannot reach an expected entry, the entry is listed in `docs/ocr.md` and in this plan. A parser fix is made only if it is strictly needed, together with a fixture test built from the Android output. The test is never weakened.

## Context

- Files involved:
  - `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/{ScreenshotSource,ImportLauncher,PendingImports,ImportConfirmationHolder,ImportConfirmationScreen}.kt`
  - `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/app/{AppContainer,AppNavigation,AppSession,LeaveGuard}.kt`, `ui/App.kt`
  - `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/{overview,banks,editor}/*`
  - `shared/src/commonMain/composeResources/values/strings.xml`
  - `shared/src/iosMain/kotlin/ws/karmanov/mycashback/ui/MainViewController.kt`
  - `shared/src/commonTest/...` (`FakeScreenshotSource`, `TestStore` with `FailingDriver` and `HeldDispatcher`, the holder tests) and `shared/src/iosTest/...` (`AppShellUiTest`, `MainPathsUiTest`)
  - `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/` (a new `ocr` package), `core/src/commonTest/.../importing/RealImportTest.kt`, `core/src/commonTest/.../parser/fixtures/FixtureFormatTest.kt`
  - `core/fixtures/real/*`
  - `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`, `data/src/commonMain/sqldelight/.../CashbackRule.sq`
  - `androidApp/build.gradle.kts`, `androidApp/src/main/AndroidManifest.xml`, `androidApp/src/main/kotlin/ws/karmanov/mycashback/{MainActivity,MyCashbackApplication}.kt`
  - `iosApp/iosApp.xcodeproj/project.pbxproj` (`OTHER_LDFLAGS`)
  - `buildSrc/build.gradle.kts`, `buildSrc/src/main/kotlin/GenerateTestFixtures.kt`
  - `gradle/libs.versions.toml`
  - `tools/fixtures/fixturegen.swift`, `tools/fixtures/generate.sh`, `tools/fixtures/paddle/*`
  - `docs/{parser-input,ui,import}.md`, `README.md`
- Related patterns:
  - plain-Kotlin state holders wrapped by `HolderViewModel`;
  - `UiMessage` mapped to strings through an exhaustive `when`;
  - `OutcomeEffect` and `popFrom` in the navigation;
  - `LeaveGuarded`;
  - fixture embedding through `GenerateTestFixtures`;
  - `testStore()`, `FailingDriver`, `HeldDispatcher` and `FakeClock` in the tests;
  - `verifyNoHardcodedText` (no Cyrillic in `*Main` sources).
- Dependencies (each with its reason; none does networking, analytics or crash reporting):
  - `com.microsoft.onnxruntime:onnxruntime-android` (MIT): runs the PaddleOCR ONNX models on Android. It is pinned to `1.32.0`, the version the reference pipeline uses; if that version is not published for Android, the newest published one is used and recorded. No transitive network code. (Task 8: pinned to `1.28.0` instead, because 1.29.0 and later bundle Microsoft 1DS telemetry with network permissions; see Task 8.)
  - Test-only, in the `androidApp` `androidTest` and `test` configurations, not packaged into the app:
    - `androidx.test:runner` and `androidx.test.ext:junit` (Apache-2.0): the instrumentation runner;
    - `org.jetbrains.compose.ui:ui-test` (already in the catalog) and `androidx.compose.ui:ui-test-manifest`, debug only (Apache-2.0): Compose UI tests on the emulator;
    - `app.cash.sqldelight:android-driver` (`libs.sqldelight.android.driver`, already in the catalog, Apache-2.0) as `androidTestImplementation`: `:data` declares it as `implementation`, so it is not on the `androidApp` test classpath otherwise, and the harness needs `AndroidSqliteDriver` for its in-memory store;
    - `kotlin("test")`, `kotlinx-coroutines-test` and `kotlinx-serialization-json`, all already in the catalog.
  - Test-only in `buildSrc`: `kotlin("test")` (JUnit 5 variant, Apache-2.0) as `testImplementation`, for the lock-file parser test.
  - iOS uses only system frameworks: Vision, PhotosUI, ImageIO and CoreGraphics.

## Development Approach

- **Testing approach**: Regular (code first, then tests).
- Complete each task fully before moving to the next.
- Gates after every task: `./gradlew allTests :androidApp:assembleDebug :androidApp:lintDebug :data:verifySqlDelightMigration`. From Task 4 on, also the instrumented tests on the API 26 emulator through `tools/android/connected-api26.sh` (below). From Task 8 on, also `./gradlew :androidApp:testDebugUnitTest` and `./gradlew -p buildSrc test`. iOS app build: `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator -destination 'platform=iOS Simulator,name=iPhone 17' -derivedDataPath build/ios.noindex build`.
- **Minimum-API emulator.** Every minimum-API check runs on the API 26 AVD stored in `~/.android/avd/Medium_Phone_2.avd` (system image `system-images;android-26;google_apis;arm64-v8a`, device `medium_phone`). The `Medium_Phone.avd` directory is a different AVD on API 36.1 and is never used for these checks. On this machine the API 26 AVD is registered by `~/.android/avd/Medium_Phone.ini` (its `AvdId` is `Medium_Phone`), and `emulator -avd` takes that registered name, not the directory name, so the script resolves the AVD by its directory, `Medium_Phone_2.avd`.
  - `tools/android/connected-api26.sh` (created in Task 4):
    - it finds the `*.ini` in `~/.android/avd` whose `path=` ends in `/Medium_Phone_2.avd` and boots that AVD with `emulator -avd <name> -no-window -no-audio -no-snapshot-save &`. `API26_AVD=<name>` overrides the lookup, for a machine with an AVD created as below;
    - it waits with `adb wait-for-device` and then polls until `getprop sys.boot_completed` is `1`;
    - it picks that emulator's serial, asserts that `adb -s <serial> shell getprop ro.build.version.sdk` prints exactly `26`, and fails otherwise without running anything;
    - it runs `ANDROID_SERIAL=<serial> ./gradlew :androidApp:connectedDebugAndroidTest`, so the tests run on that device only, even when other emulators are running.
  - An equivalent AVD on another machine is created reproducibly with: `sdkmanager "system-images;android-26;google_apis;arm64-v8a"`, then `avdmanager create avd -n my_cashback_api26 -k "system-images;android-26;google_apis;arm64-v8a" -d medium_phone`, then `API26_AVD=my_cashback_api26 tools/android/connected-api26.sh`. Use the `x86_64` image of the same API level on an Intel host.
- Code, identifiers, comments and documentation are in English. Russian appears only in `strings.xml` and in test data. No network access at run time.
- Work only in this worktree. Never touch the main checkout or its untracked screenshots.
- **CRITICAL: every task MUST include new/updated tests**
- **CRITICAL: all tests must pass before starting next task**

## Implementation Steps

### Task 1: Import confirmation and editor saving (carried-over items 1, 2, 3)

**Files:**
- Modify: `data/src/commonMain/sqldelight/ws/karmanov/mycashback/data/db/CashbackRule.sq`, `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/ImportConfirmationHolder.kt`, `ImportConfirmationScreen.kt`
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/editor/RuleEditorHolder.kt`, `RuleEditorScreen.kt`, `EditorFieldViews.kt`
- Modify: `shared/src/commonMain/composeResources/values/strings.xml`
- Modify: `data/src/commonTest/.../StoreReadsTest.kt`, `shared/src/commonTest/.../importing/ImportConfirmationHolderTest.kt`, `shared/src/commonTest/.../editor/RuleEditorHolderTest.kt`

- [x] Add `suspend fun ruleCount(bankName: String, month: YearMonth): Int` to the store: a count query only, with no schema change. It returns 0 for an unknown bank and folds the bank name the same way `bankHasRules` does.
- [x] Item 1: replace the passive `replacesExisting` notice with an explicit confirmation.
  - On `save()`, a valid form whose bank already has rules for the month (counted fresh at save time) sets `replaceConfirmation = ReplaceConfirmation(bankName, month, count)` and does not write.
  - `confirmReplace()` saves. `cancelReplace()` keeps the input.
  - The screen shows "Заменить {N} категорий банка «{bank}» на {month}?" with plural forms (`<plurals>` and `pluralStringResource`).
- [x] Item 2: the save buttons of the editor and the confirmation stay enabled except while saving.
  - `save()` on an invalid form sets a `showErrors` flag that reveals each blocker inline: a blank bank, no month selected, no category (an error under the category button), an invalid percent, and on the confirmation "Отметьте хотя бы одну строку".
  - An expired month keeps its existing message.
- [x] Item 3: compute the duplicate groups among the checked rows by the category identity the store uses (`CategoryCatalog.resolve` / `CategoryIdentity`). Mark every row that will be dropped with "Повтор: сохранится {percent} из другой строки", following the store's rule (higher percent wins, first wins a tie). Unchecked rows are ignored, and the markers update as rows are checked, edited or removed.
- [x] Tests:
  - the store: `ruleCount`;
  - the confirmation holder: the replace dialog appears only when there are existing rules, confirm writes and cancel does not;
  - each save blocker is revealed on a tap while the button stays enabled, in both holders;
  - the duplicate markers, including a tie, a higher second percent, and an unchecked duplicate that is ignored.
- [x] Run the gates. They must pass before Task 2.

### Task 2: Reads that recover, the overview's first load, the bank month and midnight (carried-over items 4, 6, 7, 8)

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/common/RecoveringReads.kt`
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/overview/{OverviewHolder,OverviewScreen}.kt`, `ui/banks/{BanksHolder,BankDetailHolder}.kt`, `ui/editor/BankField.kt` (and its users), `ui/app/{AppSession,AppNavigation}.kt`, `ui/App.kt`
- Modify: the matching holder tests, `shared/src/commonTest/.../ui/testing/TestStore.kt` (`HeldDispatcher.releaseOne()`) and `AppSessionTest.kt`

- [x] Item 4: add one operator, `Flow<T>.recoverReads(onFailure: () -> Unit)`.
  - A failure reports once per failure streak through `onFailure` (the existing `StorageFailure` message), then re-subscribes with backoff: 1 s, 2 s, 4 s and so on, capped at 30 s.
  - The streak resets after a successful emission, and `CancellationException` is never caught.
  - Apply it to every store read flow: the overview (overview, months, hint banks), the banks list, the bank screen (bank, rules, months) and the bank suggestions of the editor and the confirmation.
- [x] Item 6: the overview renders neither the non-empty layout nor the empty state until `loaded` is true; before that it shows only the title bar.
  - `loaded` becomes true only once BOTH initial reads have delivered: the banks read (`store.banks()`, which drives `isEmpty`) and the overview read of the shown month (`store.overview`). The holder keeps one flag per read and sets `loaded` from both; neither read alone sets it.
  - `isEmpty` stays reactive: it is recomputed from every emission of the banks read, so an overview that starts empty switches to the populated layout after the first save and back to the empty state when the last bank is deleted. The existing `theEmptyStateIsShownOnlyWithoutAnyBank` test stays unchanged and passing.
- [x] Item 7: `Route.BankDetail` gets a `month` (ISO). The overview passes its shown month, and `BankDetailHolder` starts on it when it is writable; otherwise it starts on the current month.
- [x] Item 8:
  - `AppSession.watchDayChange()` is a suspend loop: `delay(60 s)` followed by `onForeground()`, which is idempotent.
  - `App` runs it in `repeatOnLifecycle(STARTED)`, so it runs only while the app is in the foreground. It covers both the date crossing midnight and the month changing.
- [x] Tests:
  - with `FailingDriver`: the overview, the banks list, the bank screen and the suggestions report once and show data again after `failing = false` and the backoff, in virtual time;
  - delayed initial reads: add `HeldDispatcher.releaseOne()` (forwards only the oldest held block). With the store dispatcher held from construction, the test releases the held store blocks one at a time and records every `OverviewState`. On an empty database no recorded state has `loaded = true` with `isEmpty = false`; on a database with one bank and rules in the shown month no recorded state has `loaded = true` with `isEmpty = true` or with no groups. In both cases `loaded` turns true only after the banks read and the overview read have both delivered;
  - transitions: an initially empty overview is `loaded` and `isEmpty`; after a save it is not `isEmpty` and shows the bank; after `deleteBank` it is `isEmpty` again, with `loaded` true throughout;
  - the bank holder starts on the next month passed in;
  - `AppSessionTest`: the fake clock moves past midnight into a new month, and after 60 s of virtual time `currentMonth` changes and the cleanup runs.
- [x] Run the gates. They must pass before Task 3.

### Task 3: Navigation safety and route text (carried-over items 5, 9, 10 on iOS)

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/app/RouteText.kt`
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/app/AppNavigation.kt`, the screens that navigate
- Modify: `shared/src/iosTest/kotlin/ws/karmanov/mycashback/ui/{AppShellUiTest,MainPathsUiTest}.kt`, `shared/src/commonTest/.../ui/RouteTextTest.kt` (new), `RuleEditorHolderTest.kt`, `ImportConfirmationHolderTest.kt`

- [x] Item 5: add `NavHostController.navigateFrom(entry, route)`. It navigates only while `entry` is the current entry and its lifecycle is `RESUMED`. Use it for every forward navigation: bank rows, add buttons, rule rows, hint chips, the banks icon and the import outcome.
- [x] Item 9: routes no longer carry raw free text.
  - `RouteText.encode` and `decode` turn a string into lowercase hex of its UTF-8 bytes. An empty string means null.
  - `RuleEditor` and `ImportConfirmation` hold `bankName` encoded this way in a non-null `String` field, with a decoded accessor.
  - A bank named `null`, `%`, `/`, `#`, `?` or `50%/#1?` round-trips exactly.
- [x] Item 10 tests (iOS part):
  - `MainPathsUiTest`: a back event dispatched through the host's `NavigationEventDispatcher` (the path the iOS edge swipe takes) on a dirty editor and on a dirty confirmation shows "Выйти без сохранения?", and on a clean one leaves;
  - a fast double click on a bank row, the add button and a rule row pushes one screen;
  - a hint chip and a bank screen "add" for banks named `null` and `50%/#1?` open an editor showing the exact name.
- [x] Holder tests for the save guard: build the store on a `HeldDispatcher`, call `save()`, then call `save()` again while the first write is held, and assert one write and one `Saved`. Do this for the editor and the confirmation, including after the replace confirmation.
- [x] `AppShellUiTest`: wrap `App` in a test `LifecycleOwner`, move it to `CREATED`, move the fake clock into the next month, move it back to `STARTED`, and assert that the past month's rules are deleted and the title shows the new month. Also test the midnight refresh at the shell level by advancing the main clock 60 s while it stays `STARTED`.
- [x] `RouteTextTest`: round-trips of the special strings, Cyrillic and emoji.
- [x] Run the gates. They must pass before Task 4.

### Task 4: Android instrumented test harness and Android navigation tests (items 5, 9, 10 on Android)

**Files:**
- Modify: `androidApp/build.gradle.kts`, `gradle/libs.versions.toml`
- Create: `androidApp/src/androidTest/kotlin/ws/karmanov/mycashback/NavigationTest.kt`, `androidApp/src/androidTest/kotlin/ws/karmanov/mycashback/TestContainers.kt`
- Create: `tools/android/connected-api26.sh`

- [x] Add `testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"` and the test-only dependencies listed in Context, including `androidTestImplementation(libs.sqldelight.android.driver)`, because `:data` keeps the driver as `implementation` and `AndroidSqliteDriver` is otherwise not visible to `androidApp/src/androidTest`. Tests build an `AppContainer` on an in-memory store (`createCashbackStore(openDriver = { AndroidSqliteDriver(schema, context, null) }, …)`) and a `FakeClock`-like clock. `:data`'s own dependency declarations do not change.
- [x] Write `tools/android/connected-api26.sh` as described in Development Approach: it resolves the AVD whose directory is `Medium_Phone_2.avd` (or `API26_AVD`), boots it, waits for `sys.boot_completed`, asserts `ro.build.version.sdk` is `26` on that serial and only then runs `connectedDebugAndroidTest` with `ANDROID_SERIAL` set. It exits non-zero if the AVD is not found, does not boot or reports another API level.
- [x] Write `NavigationTest` with `runComposeUiTest`:
  - system back (`Espresso.pressBack` / `onBackPressedDispatcher.onBackPressed()`) on a dirty editor and on a dirty confirmation (fed through `PendingImports`) shows the discard dialog;
  - a double click on a bank row pushes one screen;
  - banks named `null` and `50%/#1?` round-trip into the editor;
  - `ActivityScenario.moveToState(CREATED → RESUMED)` with a moved clock runs the cleanup.
- [x] Run the gates plus `tools/android/connected-api26.sh` (the API 26 AVD `Medium_Phone_2.avd`, SDK asserted to be 26). They must pass before Task 5.

### Task 5: Shared OCR building blocks in `:core`

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/ocr/{PixelSource,LineBrightness,VerticalTiling,OcrPageBuilder}.kt`
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/ocr/{LineBrightnessTest,LineBrightnessFixtureTest,VerticalTilingTest,OcrPageBuilderTest}.kt`
- Create: `core/fixtures/real/{rows-dark,rows-selectable,tiles-2col}.pixels.json`
- Modify: `tools/fixtures/fixturegen.swift`, `tools/fixtures/generate.sh`, `core/src/commonTest/.../parser/fixtures/FixtureFormatTest.kt`

- [x] `PixelSource`: `width`, `height`, and `readArgb(left, top, width, height, into: IntArray)` with 8-bit sRGB, row-major. Platforms only supply pixels.
- [x] `LineBrightness.measure(pixels, box): Double?` implements `docs/parser-input.md` exactly:
  - the pixel rect uses floor/ceil and is clipped;
  - `Y = 0.2126 R + 0.7152 G + 0.0722 B` on 0..1;
  - the background is the median, the mean of the two middle values for an even count;
  - the text pixels are the top `max(1, n / 5)` deviations, and the result is their mean;
  - an empty rect gives null.

  It reads the box region only, so memory is bounded by the box.
- [x] `VerticalTiling.plan(width, height)`:
  - the whole image is one tile when `height ≤ 2.5 × width`;
  - otherwise tiles are `2 × width` high, overlapping by `0.25 × width`, and each tile owns its band up to the middle of each overlap;
  - `owns(tile, box)` keeps a box in the tile that owns the box's vertical centre, so a line in an overlap is reported once and a line cut by a tile edge is taken from the neighbour that holds it whole.
- [x] `OcrPageBuilder` converts engine output in original-image pixel rects (or quads, as their bounding rectangle) into an `OcrPage`: normalised top-left boxes clamped to [0, 1], invalid boxes dropped, confidence clamped, brightness from `LineBrightness`, and `imageWidth` and `imageHeight` of the oriented original.
- [x] Same-pixel brightness samples, exported by the fixture tool that wrote the committed brightness values:
  - add a `pixels` mode to `fixturegen.swift` (and `tools/fixtures/generate.sh pixels`, which needs only Xcode, no Docker). It decodes each `core/fixtures/real/<shot>.jpg` exactly as `annotate` does (the same sRGB RGBA8 drawing), takes the committed boxes of `<shot>.vision.json` and `<shot>.paddle.json`, and writes `<shot>.pixels.json`;
  - the boxes are chosen deterministically: the first and the last line of each engine's fixture, so 4 boxes per screenshot and 12 in total, covering the dark theme, the light theme and the dimmed rows of `rows-selectable`;
    - Done with one addition: the first and the last line of every fixture are all bright (the dimmest of them measures 0.45), so the dimmest line of each engine's fixture is sampled too. Repeats are skipped, which gives 16 samples: 6 for `rows-dark`, 6 for `rows-selectable` (including its dimmed rows, 0.16 and 0.14) and 4 for `tiles-2col`. Each sample also carries the line's `text`.
  - each sample holds the engine, the line index, the normalised box as committed, the image size, the crop origin and size (the floor/ceil pixel rect of the box, clipped), and the crop's RGB bytes as base64, row-major;
  - `FixtureFormatTest` treats `.pixels.json` as its own fixture kind: it is not parsed as a parser input, and each sample is checked for a crop size that matches its box and a byte count of `3 × width × height`.
- [x] Tests:
  - brightness on synthetic pixel arrays: odd and even counts, `k` for small `n`, rounding of the box outwards, clipping, an empty box, a dark and a light theme;
  - `LineBrightnessFixtureTest` (common, runs on every target in `allTests`): for every sample it builds a `PixelSource` that serves the crop at its origin inside an image of the original size, measures the committed box with `LineBrightness.measure`, and compares the result with the `brightness` of that line in the committed `<shot>.<engine>.json` within **0.0001** (the fixture values are rounded to 4 decimals; the pixels are identical, so any larger difference is a formula error). The maximum deviation is printed;
  - tiling: a normal screenshot gives one tile, 1300×6000 gives several tiles with full coverage, and the ownership rule holds for lines in an overlap;
  - page building: quad to rect, normalisation, dropped invalid boxes.
- [x] Run the gates. They must pass before Task 6.

### Task 6: Expected real-import entries as fixture data

**Files:**
- Create: `core/fixtures/real/{rows-dark,rows-selectable,tiles-2col}.import.json`
- Modify: `core/src/commonTest/.../importing/RealImportTest.kt`, `core/src/commonTest/.../parser/fixtures/{FixtureFormatTest,FixtureModel}.kt`, `shared/build.gradle.kts` (embed pattern), `buildSrc/src/main/kotlin/GenerateTestFixtures.kt`, `docs/parser-input.md`

- [x] Move the expected `CashbackImport.entries` rows of the three real screenshots from `RealImportTest` into `<shot>.import.json`. Each entry has: `categoryId` (null for unknown), `key` (for unknown entries, e.g. "туту отели"), `percent`, `upTo`, `selected`, `baseRate`, `match`, in the expected order. No expectation changes.
- [x] `RealImportTest` reads these files, still checks both engines and keeps its other assertions. `FixtureFormatTest` accepts and validates the new suffix.
- [x] Extend `GenerateTestFixtures` with an optional `binaryFixtures` collection, embedded base64-chunked as `EmbeddedFixtures.binaries: Map<String, ByteArray>`. `:shared` embeds `real/*.jpg` and `real/*.import.json` for the iOS device tests.
  - Done as: the screenshots go into `binaries`; the `.import.json` files are text and go into `files` with the engine inputs (`real/*.{vision,paddle,import}.json`). `:shared` no longer embeds the `.expected.json` and `.pixels.json` files it never read (about 1.1 MB).
- [x] Add a small common test helper in `:shared` commonTest that compares a full `List<ImportedEntry>` with an `.import.json` the way `RealImportTest` does: known categories by id, unknown ones by `categoryKey`, no missing and no extra entries, in order. A unit test checks it against the paddle and vision fixture pages.
- [x] Run the gates. They must pass before Task 7.

### Task 7: Screenshot source contract and the import session (common)

**Files:**
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/ScreenshotSource.kt`
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/{ImportSession,ScreenshotInbox,ImportDialogs}.kt`
- Delete: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/ImportLauncher.kt` (replaced)
- Modify: `ui/app/{AppContainer,AppNavigation}.kt`, `ui/overview/*`, `ui/common/UiMessage.kt`, `ui/app/Messages.kt`, `strings.xml`
- Modify: `shared/src/commonTest/.../importing/{FakeScreenshotSource,ImportEndToEndTest}.kt`; Create: `ImportSessionTest.kt`, `ScreenshotInboxTest.kt`

- [x] New contract. Delivered imports need the same recognition and progress path as picks, so the delivered flow carries screenshot handles instead of pages:
  ```kotlin
  interface Screenshot // an opaque platform handle
  interface ScreenshotSource {
      suspend fun pickScreenshots(limit: Int): PickResult // Picked(list) | Cancelled
      suspend fun recognise(screenshot: Screenshot): RecognitionResult // Page(OcrPage) | Failed(ScreenshotFailure)
      val delivered: Flow<List<Screenshot>> // empty until the share-target stage
  }
  ```
  `ScreenshotFailure` keeps `IMAGE_UNREADABLE` and `RECOGNITION_FAILED`.
- [x] `ScreenshotInbox` is a hot, buffered stream with no replay and `offer(list)`. Both platform sources expose it as `delivered`. In this stage nothing offers to it, so the share-target stage only adds a producer.
- [x] `ImportSession(source, pendingImports, scope)` lives in `AppContainer`, scoped to the process, so it survives Android Activity recreation. It replaces `ImportLauncher`.
  - Its states: `Idle`, `Picking`, `TooMany(selected, limit)`, `Recognising(index, total)` and `Finished(outcome, prefill)`.
  - `pick(prefill)` runs only from `Idle`.
  - A result above `MAX_SCREENSHOTS = 10` becomes `TooMany` before any `recognise` call. `pickAgain()` re-opens the picker, and `cancel()` returns to `Idle`.
  - The screenshots are recognised one by one with progress.
  - `cancel()` during recognition cancels the job and returns to `Idle`, with no outcome and no pending import.
  - A failure maps to `Failed(UiMessage.ScreenshotFailed(reason))`, and an unexpected exception maps to `RECOGNITION_FAILED`.
  - Empty entries map to `NothingRecognised`, and otherwise `Confirm(importId)`.
  - `consume()` is called once navigation has acted.
  - Delivered lists go through the same path, queued while another import runs.
- [x] UI at the navigation root:
  - a modal progress dialog with "Распознаём скриншот {i} из {n}", a progress indicator and "Отмена"; system back and the iOS back dispatch cancel too;
  - the too-many dialog ("Можно выбрать не больше {limit} скриншотов. Выбрано: {n}.", "Выбрать снова" and "Отмена");
  - the existing "Ничего не распознано" dialog with "Ввести вручную".

  `Finished(Confirm)` navigates through `navigateFrom`. Cancelling or leaving returns to the screen the user was on.
- [x] `FakeScreenshotSource`: a queue of pick results and per-screenshot results that can each be held on a `CompletableDeferred`, plus a recorded list of `recognise` calls. The apps still pass `null`, so the entry point stays hidden.
- [x] `ImportSessionTest`:
  - progress for 3 screenshots;
  - cancel during the second one: no further `recognise` call and no confirmation;
  - `IMAGE_UNREADABLE`, `RECOGNITION_FAILED` and a thrown exception;
  - an empty parse result;
  - a multi-screenshot import from the real fixture pages gives the combined entries;
  - 11 screenshots from a "fallback picker that ignores the limit" give `TooMany` with zero `recognise` calls, then `pickAgain` with 3 succeeds;
  - a cancelled picker;
  - a delivered list.
- [x] `ScreenshotInboxTest`: buffering before collection, and no replay to a later collector. Update `ImportEndToEndTest` and the iOS UI tests that used `ImportLauncher`.
- [x] Run the gates. They must pass before Task 8.

### Task 8: Android model files, licences, ABIs and ONNX Runtime

**Files:**
- Create: `tools/models/fetch-paddle-models.sh`, `androidApp/ocr-models.lock`, `androidApp/src/main/assets/ocr/{PP-OCRv6_det_small.onnx,cyrillic_PP-OCRv5_rec_mobile.onnx}`, `THIRD_PARTY_NOTICES.md`, `androidApp/src/main/assets/licenses/third_party_notices.txt`, `tools/fixtures/paddle/no_cls_check.py`
- Create: `buildSrc/src/main/kotlin/OcrModelLock.kt`, `buildSrc/src/test/kotlin/OcrModelLockTest.kt`
- Modify: `androidApp/build.gradle.kts`, `gradle/libs.versions.toml`, `buildSrc/build.gradle.kts`

- [x] Before any change, build `:androidApp:assembleDebug` and `:androidApp:assembleRelease` on the current tree and record the APK sizes (the "before" numbers).
  - Before: debug 14,324,257 bytes, release (unsigned) 10,054,750 bytes. After this task: debug 116,319,975 bytes, release 77,347,842 bytes. The native libraries are stored uncompressed (AGP default for minSdk ≥ 23): `libonnxruntime.so` is 28,637,280 bytes for arm64-v8a, 20,388,560 for armeabi-v7a and 34,640,104 for x86_64 (debug only). The two models add 18,003,686 bytes, also stored.
- [x] Write the fetch script. It downloads the two files from the pinned URLs and verifies SHA-256 and size against `ocr-models.lock`. It is a developer tool, run once; the files are then committed.
- [x] Add the `verifyOcrModels` task (it checks the checksums, offline), make `preBuild` depend on it, and add `androidResources { noCompress += "onnx" }`. The lock-file parser and the checksum check are plain Kotlin in `buildSrc/src/main/kotlin/OcrModelLock.kt`, used by the task.
  - The task also fails on an `.onnx` file in `assets/ocr/` that the lock does not list.
- [x] Add the `onnxruntime-android` dependency.
  - **Pinned to 1.28.0, not 1.32.0.** From 1.29.0 on, the Android AAR ships Microsoft 1DS telemetry. It contains the `ai.onnxruntime.TelemetryInitializer` ContentProvider, started at app launch. That provider creates an HTTP client that reads `android_id` and listens to network and battery state. The native library posts to `https://mobile.events.data.microsoft.com/OneCollector/1.0`, and the AAR adds the `INTERNET` and `ACCESS_NETWORK_STATE` permissions. This breaks the plan's "no networking, analytics or crash reporting" rule. 1.28.0 is the newest release without any of it: no telemetry classes, no provider, no permissions, and no endpoint in `libonnxruntime.so`. It runs both models (IR 10, opsets 11 and 14). Task 9's device test against the unchanged expected entries checks parity with the 1.32.0 reference. A future bump that brings telemetry back fails `verifyManifestPermissions`.
- [x] ABIs: `defaultConfig.ndk.abiFilters` holds `arm64-v8a` and `armeabi-v7a`, and the `debug` build type adds `x86_64`.
- [x] Notices: the Apache-2.0 text and attribution for the PaddleOCR models (PaddlePaddle) and the RapidOCR ONNX conversion (RapidAI), and the MIT text for ONNX Runtime. Packaged as an APK asset.
  - The asset `licenses/third_party_notices.txt` also reproduces ONNX Runtime's own `ThirdPartyNotices.txt` (v1.28.0) for the components compiled into its binary. `THIRD_PARTY_NOTICES.md` holds the summary table.
- [x] Reference check: run `no_cls_check.py` in the existing image (`docker run --network none -v …:ro --entrypoint python my-cashback-fixtures-paddle …`). It runs the reference with `use_cls=False` on the three screenshots and diffs its lines against the committed `paddle` fixtures. Record the result for `docs/ocr.md`.
  - Result (rapidocr 3.10.1, onnxruntime 1.32.0): `use_cls=False` gives the same lines as the committed `paddle` fixtures on all three screenshots: rows-dark 5 lines, rows-selectable 18, tiles-2col 7. Every line has the same text and order, and the boxes and confidences are equal at 4 decimals (max deviation 0.000050, i.e. rounding). `use_cls=True` matches too. The models in the image have the lock's SHA-256s (det `090f04ab…`, rec `90f761b4…`). The script exits 1 when the `use_cls=False` run differs.
- [x] Add `verifyManifestPermissions`: it fails when the merged release manifest has any `<uses-permission>`, and is wired into `:androidApp:check`.
  - It also catches `uses-permission-sdk-23`/`-sdk-m`. The parsing lives in `buildSrc/src/main/kotlin/ManifestPermissions.kt`, tested in `ManifestPermissionsTest`.
  - The merged manifest already requested `${applicationId}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, added by androidx.core. The app manifest now removes it (`tools:node="remove"`). Its only user in the APK is `ContextCompat.registerReceiver` for Compose's `DOCK_EVENT` listener, a system broadcast that is delivered without it.
- [x] Lock-file parser test in `buildSrc/src/test/kotlin/OcrModelLockTest.kt` (a test in `androidApp/src/test` cannot see `buildSrc` classes): add `testImplementation(kotlin("test"))` and `tasks.test { useJUnitPlatform() }` to `buildSrc/build.gradle.kts`; cover a valid lock, a missing field, a bad checksum format, a size mismatch and a checksum mismatch on a temporary file.
- [x] Run the gates, `./gradlew -p buildSrc test` and `verifyOcrModels`. Confirm that the release APK contains only the two ABIs (`unzip -l`). They must pass before Task 9.
  - All gates pass: `allTests`, assembleDebug/Release, lintDebug, testDebugUnitTest, `:androidApp:check`, the migration check, `-p buildSrc test` (12 tests), `verifyOcrModels`, `connected-api26.sh` (5/5 on API 26) and the iOS app build. The release `lib/` has only `arm64-v8a` and `armeabi-v7a`; debug adds `x86_64`.

### Task 9: Android ONNX recognition pipeline

**Files:**
- Create: `androidApp/src/main/kotlin/ws/karmanov/mycashback/ocr/{ImageDecoding,BitmapPixels,PaddleDetector,DbPostProcess,PaddleRecognizer,CtcDecoder,PaddleOcrEngine,ImageResize}.kt`
- Create: `androidApp/src/test/kotlin/ws/karmanov/mycashback/ocr/{DbPostProcessTest,CtcDecoderTest,ImageDecodingTest}.kt`
- Create: `androidApp/src/androidTest/kotlin/ws/karmanov/mycashback/ocr/{PaddleImportTest,PaddleBrightnessTest,PaddleEngineTest}.kt`; androidTest assets synced from `core/fixtures/real/*.{jpg,import.json,paddle.json,pixels.json}`

- [x] Decoding:
  - read the stream from the `ContentResolver` (no copy to app storage) and read the orientation with the platform `android.media.ExifInterface(InputStream)`, available since API 24, so no new dependency;
  - decode with `BitmapFactory`, `inPreferredColorSpace = SRGB` and `ARGB_8888`, using an `inSampleSize` that keeps at most 8.4 MP (1300×6000 decodes at full size);
  - apply the EXIF rotation or flip;
  - report the original oriented size;
  - a decode failure becomes `IMAGE_UNREADABLE`.
  - Done with one addition: `ExifInterface` reads through `FullReadInputStream`. API 26's `ExifInterface` checks the format with one 5000-byte read and silently drops the EXIF data when that read comes back short, which a pipe-backed content stream can do. A file under 5000 bytes still loses its orientation on API 26; no screenshot is that small.
- [x] Detection, mirroring rapidocr 3.10.1:
  - the image is split by `VerticalTiling`, and each tile is resized as the reference resizes a whole image: longest side ≤ 2000, then shortest side ≥ 736, each side rounded to a multiple of 32;
  - channels go in BGR order, normalised as `(x / 255 − 0.5) / 0.5`, in NCHW layout;
  - DB post-processing in pure Kotlin: threshold 0.3, a 2×2 dilation, connected components → axis-aligned boxes, the mean probability score ≥ 0.5 (`box_thresh`), unclip ratio 1.6 (distance = area × 1.6 / perimeter), the minimum side 3 before and 5 after unclip, at most 1000 candidates;
  - boxes are mapped back to original pixels and kept by tile ownership.
  - Done as specified. The resize is a pure-Kotlin port of `cv2.resize` `INTER_LINEAR` (`ImageResize.kt`, rounded back to 8 bits), and sizes round half to even as Python does. One difference from the reference: an image over 2000 px is resized once from the original to the detector size, where rapidocr resizes twice.
- [x] Recognition:
  - crops are axis-aligned;
  - batches of 6 are sorted by aspect ratio; each crop is 48 px high, the width is `48 × max(320/48, max ratio in the batch)`, and the crop is resized to `min(width, ceil(48 × ratio))` and zero-padded on the right, BGR, normalised like detection;
  - CTC greedy decoding uses the metadata `character` list (blank at 0, a space appended);
  - the confidence is the mean of the kept character probabilities, and lines under 0.5 (`text_score`) or empty are dropped.
  - Like the reference, a crop at least 1.5 times taller than wide is turned 90° counter-clockwise (`get_rotate_crop_image`). The character list comes from the model metadata: 850 characters, plus the blank and the space, give the model's 852 classes.
- [x] Assembly goes through `OcrPageBuilder` with `BitmapPixels` for brightness. Lines keep the engine output order: boxes sorted top-to-bottom, then left-to-right.
- [x] `PaddleOcrEngine`:
  - the sessions are created lazily on the first `recognise` under a `Mutex`, reused, and released by `release()`, which is deferred while a recognition runs;
  - it runs on `Dispatchers.Default`, with `ensureActive()` between tiles and batches, and `RunOptions.setTerminate(true)` on cancellation;
  - any exception from ONNX Runtime becomes `RECOGNITION_FAILED`.
  - Recognitions run one at a time under the `Mutex`. Each model loads from a memory-mapped APK asset (`AssetOcrModels`), and the CPU arena is off because input sizes change with every image. A model run that cancellation terminates is reported as a cancellation, not as `RECOGNITION_FAILED`.
- [x] JVM unit tests:
  - DB post-processing on hand-made probability maps: threshold, unclip, minimum size and score filters;
  - CTC on hand-made logits: repeats, blanks and confidence;
  - sample-size and orientation matrix math.
  - Done: 34 JVM tests in `DbPostProcessTest`, `CtcDecoderTest`, `ImageDecodingTest` and `PaddlePreprocessingTest` (detector sizes, reading order, batching, rotation, the linear resize, the BGR planes). `testImplementation(kotlin("test-junit"))` is the JUnit 4 variant of `kotlin("test")`, which AGP runs. The Android `Matrix` side of the orientation is checked on the device by `ImageDecodingDeviceTest`, for all 8 orientations and for sampling a 12 MP image.
- [x] Instrumented tests on API 26:
  - `PaddleImportTest`: each real screenshot through the real engine and `CashbackImport.entries`, compared in full with `<shot>.import.json`; timing per screenshot is logged and recorded;
  - an EXIF-rotated copy, written to the test's cache dir, gives the same entries;
  - `rows-selectable` stacked 5 times (797×6400) gives each line 5 times with boxes matching the single run at IoU ≥ 0.7, with no out-of-memory error;
  - random bytes give `IMAGE_UNREADABLE`;
  - a corrupt model gives `RECOGNITION_FAILED`;
  - cancellation stops the run;
  - `PaddleEngineTest`: lazy creation, reuse, release, and recreation after release;
  - `PaddleBrightnessTest` (the Android decoding check, separate from the shared same-pixel regression of Task 5): brightness from `BitmapFactory` pixels against the fixture values, within 0.02 (a different JPEG decoder from the fixture tool), with the maximum deviation logged. It also measures the `<shot>.pixels.json` crops through `BitmapPixels` built from those exact bytes and expects the Task 5 tolerance of 0.0001, so a difference is attributed to decoding and not to the pixel plumbing.
  - Results on the API 26 emulator (`Medium_Phone_2.avd`, arm64):
    - all three screenshots give exactly their `.import.json` entries. The Android line counts equal the reference (rows-dark 5, rows-selectable 18, tiles-2col 7);
    - time per screenshot: rows-dark 450 ms including session creation (370 ms warm), rows-selectable 487 ms (479 ms warm), tiles-2col 384 ms (367 ms warm);
    - the EXIF-rotated copy (stored turned 90°, tagged `ROTATE_270`) gives the same entries in 524 ms;
    - the 797×6400 stack gives 90 lines for 18 × 5, minimum IoU 0.852, in 2.5 s and 20 model runs, and its import equals the single screenshot's. 9 of the 90 lines differ from the single run only in letter case ("ОтелИ" against "Отели"), because each tile gives the detector other context; the parser ignores case, so the test compares text without case;
    - cancellation after the first model run returns in 4 ms, and no further model run starts;
    - brightness: the `BitmapFactory` pixels deviate at most 0.00027 over 61 lines (both engines' boxes); the same-pixel check deviates at most 0.000048 over the 16 samples;
  - The fixtures are synced by `:androidApp:syncOcrTestFixtures` into the test APK's `real/` assets. The `.vision.json` files are synced too, because the same-pixel samples include Vision lines. `ImageDecodingDeviceTest` and `OcrTestSupport.kt` are extra androidTest files.
- [x] If an expected entry is not reached, stop and record it in `docs/ocr.md` and in this plan, with the raw Android lines. Apply only a strictly needed parser fix, with a fixture test.
  - Not needed: every expected entry is reached on Android with ONNX Runtime 1.28.0, and the parser is unchanged.
- [x] Run the gates, the unit tests and the instrumented tests (`tools/android/connected-api26.sh`). They must pass before Task 10.
  - All pass: `allTests`, assembleDebug/Release, lintDebug, testDebugUnitTest (34), `:androidApp:check`, the migration check, `-p buildSrc test`, `connected-api26.sh` (17/17 on API 26) and the iOS app build.

### Task 10: Android picker, source and wiring

**Files:**
- Create: `androidApp/src/main/kotlin/ws/karmanov/mycashback/ocr/{ActivityPickerBridge,AndroidScreenshotSource,MemoryPressure}.kt`
- Modify: `MainActivity.kt`, `MyCashbackApplication.kt`, `androidApp/src/main/AndroidManifest.xml`, `PaddleOcrEngine.kt` (read-only state for tests)
- Create: `androidApp/src/test/kotlin/ws/karmanov/mycashback/ocr/MemoryPressureTest.kt`
- Create: `androidApp/src/androidTest/kotlin/ws/karmanov/mycashback/ocr/{PickerBridgeTest,AndroidImportFlowTest,MemoryReleaseTest}.kt`
- Create (added): `androidApp/src/androidTest/AndroidManifest.xml`, `androidApp/src/androidTest/java/ws/karmanov/mycashback/ocr/TestScreenshotProvider.java`

- [x] `ActivityPickerBridge` is process-scoped.
  - `MainActivity` registers `PickMultipleVisualMedia(MAX_SCREENSHOTS)` in `onCreate` and attaches the launcher, then detaches it on destroy.
  - `pick(limit)` launches `PickVisualMediaRequest(ImageOnly)` and suspends on a process-level `CompletableDeferred`, so a result that arrives after Activity recreation still completes it.
  - An empty result means `Cancelled`.
  - Done. `MyCashbackApplication.pickerBridge` holds it, and `register(activity)` registers the contract and detaches on `ON_DESTROY`. A detach of a stale launcher (the old Activity destroyed after the new one was created) keeps the new one. With no Activity attached, a pick is `Cancelled`. A cancelled caller forgets its pick, and its late result is dropped. It implements the small `ScreenshotPicker` interface, which the source takes, so the UI test can stub the picker.
- [x] Add the documented Photo Picker backport entry (`com.google.android.gms.metadata.ModuleDependencies` service with `photopicker_activity:0:required`) for API 26–29. Without it the contract falls back to `ACTION_OPEN_DOCUMENT`, which ignores the maximum; the common check covers that.
- [x] `AndroidScreenshotSource(bridge, engine, contentResolver, inbox)`: a `Screenshot` wraps a content `Uri`, and nothing is persisted. `MyCashbackApplication` passes it to the container.
- [x] Memory pressure:
  - `MemoryPressure.shouldRelease(level)` is true for `TRIM_MEMORY_RUNNING_LOW`, `TRIM_MEMORY_RUNNING_CRITICAL` and every level at or above `TRIM_MEMORY_BACKGROUND`; it is false for `TRIM_MEMORY_RUNNING_MODERATE` and `TRIM_MEMORY_UI_HIDDEN`;
  - `MyCashbackApplication.onTrimMemory(level)` calls `engine.release()` when it is true, and `onLowMemory()` always calls it;
  - the release stays deferred while a recognition is active: the sessions are closed when the running recognition finishes, never under it;
  - `PaddleOcrEngine` exposes read-only `isLoaded` and `activeRecognitions` for the tests.
  - Done. `activeRecognitions` counts the recognition from decoding to its last model run (0 or 1, as they run one at a time), and a release requested meanwhile closes the sessions when it reaches 0. `onTrimMemory` and `onLowMemory` touch the engine only if it was ever created.
- [x] Tests:
  - `MemoryPressureTest` (JVM): every `TRIM_MEMORY_*` constant against `shouldRelease`;
  - `MemoryReleaseTest` (instrumented, through the application wiring): get the `MyCashbackApplication` instance and its container's engine; recognise a real screenshot so `isLoaded` is true; call `onTrimMemory(TRIM_MEMORY_RUNNING_LOW)` and assert `isLoaded` is false; recognise again and assert `isLoaded` is true and the entries still match `<shot>.import.json` (lazy recreation); repeat with `TRIM_MEMORY_RUNNING_CRITICAL`, `TRIM_MEMORY_BACKGROUND` and `onLowMemory()`; `TRIM_MEMORY_RUNNING_MODERATE` leaves `isLoaded` true; a notification sent while the stacked 797×6400 image is being recognised (`activeRecognitions = 1`) leaves `isLoaded` true until that recognition completes with correct lines, after which `isLoaded` is false;
  - `PickerBridgeTest`: a result delivered to a re-registered launcher completes the pending pick, and a cancelled pick gives `Cancelled`;
  - `AndroidImportFlowTest` (Compose UI with a source whose picker is stubbed to return the androidTest asset URIs of a real screenshot): "Добавить" offers "Из скриншотов", progress is shown, the confirmation lists the entries, and the app's files and cache dirs gain no files;
  - `verifyManifestPermissions` passes.
  - Done. The real screenshot reaches the app as a content URI from `TestScreenshotProvider`, a provider in the androidTest manifest that serves the test APK's synced assets. It runs in the test APK's own process, so the app reads it across processes as it would a picked image. It is Java because that APK leaves out the Kotlin standard library. A `delayMs` parameter keeps the progress dialog up long enough to be seen. `PickerBridgeTest` reproduces the recreation with the Activity result registry (save state, unregister, restore, register again under the same key) and also checks `MainActivity` attaching across `recreate()` and detaching when destroyed. `MemoryReleaseTest` recognises through `app.container.screenshotSource`. The stacked image under `TRIM_MEMORY_RUNNING_CRITICAL` gives 90 lines and the expected entries, and its sessions are freed only after it ends.
- [x] Run the gates and the instrumented tests (`tools/android/connected-api26.sh`). They must pass before Task 11.
  - All pass: `allTests`, assembleDebug/Release, lintDebug, testDebugUnitTest (36), `:androidApp:check` (with `verifyManifestPermissions`), the migration check, `-p buildSrc test`, `connected-api26.sh` (24/24 on API 26) and the iOS app build.

### Task 11: iOS Vision source, picker and wiring

**Files:**
- Create: `shared/src/iosMain/kotlin/ws/karmanov/mycashback/ui/importing/ios/{CgImagePixels,VisionRecognizer,PhotoPicker,IosScreenshotSource}.kt`
- Modify: `shared/src/iosMain/kotlin/ws/karmanov/mycashback/ui/MainViewController.kt`, `shared/build.gradle.kts` (linker options for Vision and PhotosUI on the test binaries), `iosApp/iosApp.xcodeproj/project.pbxproj` (`OTHER_LDFLAGS`: `-framework Vision -framework PhotosUI`)
- Create: `shared/src/iosTest/kotlin/ws/karmanov/mycashback/ui/importing/ios/{VisionImportTest,VisionBrightnessTest}.kt`
- Create (added): `shared/src/iosMain/.../importing/ios/ImageDecoding.kt`, `shared/src/iosTest/.../importing/ios/{ImageDecodingTest,VisionTestSupport}.kt`

- [x] Decoding: `CGImageSourceCreateThumbnailAtIndex` with `CreateThumbnailWithTransform` (applies the orientation) and `ThumbnailMaxPixelSize` set to the longest side, capped so the decoded image stays ≤ 8.4 MP. It is drawn into an sRGB RGBA8 context exactly as `fixturegen` does, and `CgImagePixels` supplies the pixels. Unreadable data gives `IMAGE_UNREADABLE`.
  - Done in `ImageDecoding.kt`, with `CreateThumbnailFromImageAlways` so an embedded EXIF thumbnail is never used. The upright original size comes from the image properties (`PixelWidth`/`PixelHeight`, sides swapped for orientations 5–8) and is what the page reports when the image was scaled down. `maxPixelSize` rounds the short side up and steps down until the product is ≤ 8,400,000. ImageIO decodes a truncated JPEG as a complete, partly grey image, so truncation is not detected; noise, an empty file and a JPEG start marker followed by noise are unreadable.
- [x] `VisionRecognizer`:
  - the settings from Overview; each `VerticalTiling` tile is a cropped `CGImage`;
  - `perform` runs on a background queue inside `suspendCancellableCoroutine`, with `request.cancel()` on cancellation;
  - boxes are converted from Vision's bottom-left origin per tile to the original pixels, then built through `OcrPageBuilder`;
  - an error gives `RECOGNITION_FAILED`.
  - Done. The request runs on the global default queue and its `CGImage` tile is released there when Vision is done, so a cancelled request never loses its image. A cancelled run checks `ensureActive()` before the next tile and drops the late result. Lines keep Vision's order within a tile, and the tiles go top to bottom.
- [x] `PhotoPicker`: `PHPickerViewController` with `PHPickerConfiguration()` (no photo library, so no permission and no Info.plist key), `selectionLimit = limit` and `filter = imagesFilter`, presented from the hosting view controller. Results are `NSItemProvider` handles, loaded with `loadDataRepresentation` into memory (no file copy).
  - Done. The picker presents from the top-most controller presented over the host, holds the host weakly and holds its delegate strongly while it is on screen. An empty result, a swipe-down (`presentationControllerDidDismiss`) or no attached host gives `Cancelled`, and a cancelled caller dismisses the picker. `loadImageData` loads `public.image` with `loadDataRepresentation` and cancels its `NSProgress` on cancellation. The picker UI itself is not automated: it runs out of process, so there is no simulator test of picking (manual acceptance in Post-Completion).
- [x] `createIosAppContainer` passes an `IosScreenshotSource`, and `MainViewController` gives it the presenting controller.
  - `createIosAppContainer(directory, picker)` builds the source; `MainViewController` attaches the `ComposeUIViewController` to the same picker. The import entry point is therefore visible on iOS now. `StoreWiringTest` checks that the container has an `IosScreenshotSource`.
- [x] Tests on the simulator:
  - `VisionImportTest`: each real screenshot (embedded bytes) through the real Vision pipeline and `CashbackImport.entries`, compared in full with `<shot>.import.json`; timing is logged;
  - an orientation-tagged copy written with `CGImageDestination` gives the same entries;
  - a 5× stacked `rows-selectable` gives repeated lines;
  - garbage bytes give `IMAGE_UNREADABLE`;
  - `VisionBrightnessTest` (the iOS decoding check, separate from the shared same-pixel regression of Task 5, which also runs on the iOS targets through `allTests`): brightness through the app's own decoding and `CgImagePixels` on the fixture boxes of both engines' fixtures matches the committed values within 0.001.
  - Measure language correction off and on, and record both.
  - **Vision on the simulator needs a booted device.** In a process started with `simctl spawn --standalone`, which is how KGP runs `iosSimulatorArm64Test` by default, every Vision request (text recognition, even plain text-rectangle detection) succeeds with zero results and no error. The same binary on a booted simulator recognises everything. `shared/build.gradle.kts` therefore sets `standalone = false` on the `:shared` simulator test task, boots `iosSimulatorDevice` first (`simctl bootstatus -b`), and shuts it down afterwards through `shutdownTestSimulator`, unless it was already running. `:core` and `:data` keep the standalone default.
  - Results on the iPhone 17 simulator (iOS 26.5), language correction off:
    - all three screenshots give exactly their `.import.json` entries. Line counts: rows-dark 5, tiles-2col 7, rows-selectable 18 (the macOS fixture has 19);
    - time per screenshot: rows-dark 1.0–1.3 s (the first request, with Vision's model load), tiles-2col 0.7–1.0 s, rows-selectable 0.8 s;
    - the orientation-tagged copy (stored turned 90° clockwise, EXIF orientation 8, JPEG) is decoded upright at 797 × 1280 and gives the same entries in 0.8 s;
    - the 797 × 6400 stack gives 90 lines for 18 × 5, each line once per copy at IoU ≥ 0.7 (minimum 0.737), in 3.9 s, and its import equals the single screenshot's. All category lines (those with a "%") read the same as in the single run. 16 of the 90 lines are read differently, all of them decorations: the "premium" badge (e.g. "premičm"), the tutu logo ("CUCU", "tUtU") and the trailing dash of "Только по кредитной карте-". The test therefore requires the same text (ignoring case) only for lines with a percent, and logs the rest;
    - cancelling 300 ms into the stacked run returns at 341 ms;
    - an `NSItemProvider` holding a real JPEG goes through `IosScreenshotSource` (loaded in memory) to the expected entries; a text-only provider and a foreign `Screenshot` are `IMAGE_UNREADABLE`;
    - brightness on the app's decoding: 61 lines of both engines' fixtures, maximum deviation 0.00005 (tolerance 0.001).
  - Language correction, measured on all three screenshots: **off** reaches all expected entries (5, 4 and 10); **on** reaches them on tiles-2col and rows-selectable, but on rows-dark it reads the telecom line so that it matches `TOLERANT` instead of `EXACT`. Correction stays off, as the Overview decided. Times are the same within noise (off 0.7–1.0 s, on 0.7–1.0 s).
- [x] Build the iOS app with `xcodebuild` into `build/ios.noindex`. Check that `Info.plist` has no new usage-description keys.
  - Builds; the built `Info.plist` has no `*UsageDescription` key, and the app links `Vision`, `PhotosUI` and `ImageIO` (`otool -L`).
- [x] Run the gates. They must pass before Task 12.
  - All pass: `allTests` (`:shared` on iOS 225 tests, with the Vision tests on the booted simulator), assembleDebug/Release, lintDebug, testDebugUnitTest, `:androidApp:check`, the migration check, `-p buildSrc test`, `connected-api26.sh` (24/24 on API 26, `emulator-5554`) and the iOS app build.

### Task 12: Verify acceptance criteria

- [x] Run `./gradlew allTests :androidApp:assembleDebug :androidApp:assembleRelease :androidApp:lintDebug :androidApp:testDebugUnitTest :androidApp:check :data:verifySqlDelightMigration` and `./gradlew -p buildSrc test`.
  - Both pass with `--rerun-tasks`, so nothing came from the cache: the gates in 18 min 52 s (`verifyOcrModels` and `verifyManifestPermissions` included), and buildSrc with 12 tests (`OcrModelLockTest` 10, `ManifestPermissionsTest` 2).
- [x] Run `tools/android/connected-api26.sh`: it boots the API 26 AVD `Medium_Phone_2.avd`, asserts `ro.build.version.sdk` is `26` and runs `:androidApp:connectedDebugAndroidTest` on that serial only.
  - It resolved the AVD `Medium_Phone` (directory `Medium_Phone_2.avd`), booted it as `emulator-5554` on API 26 (Android 8.0.0), and all 24 tests passed: NavigationTest 5, PaddleImportTest 5, PickerBridgeTest 4, PaddleEngineTest 3, ImageDecodingDeviceTest 2, MemoryReleaseTest 2, PaddleBrightnessTest 2, AndroidImportFlowTest 1.
- [x] Run `./gradlew :shared:iosSimulatorArm64Test --tests '*Vision*'` and the iOS simulator app build.
  - VisionImportTest 7/7 and VisionBrightnessTest 1/1 pass on the booted iPhone 17 simulator. The `xcodebuild` build into `build/ios.noindex` succeeds.
- [x] Record the APK sizes after the change (debug and release) and the per-ABI split from `unzip -l` of `lib/*`.
  - Debug: 116,369,362 bytes (14,324,257 before the stage). Release (unsigned): 77,364,394 bytes (10,054,750 before).
  - `lib/*` (uncompressed) per ABI, as `libonnxruntime.so` + `libonnxruntime4j_jni.so` + `libandroidx.graphics.path.so`:
    - arm64-v8a: 28,637,280 + 111,648 + 9,952 = 28,758,880 bytes;
    - armeabi-v7a: 20,388,560 + 81,584 + 7,224 = 20,477,368 bytes;
    - x86_64 (debug only): 34,640,104 + 100,016 + 10,104 = 34,750,224 bytes.
  - Both APKs also store the two models (`assets/ocr/`), 9,929,594 + 8,074,092 = 18,003,686 bytes.
- [x] Check that the merged manifest has no permissions, that the release APK has only the two ABIs, and that the dependency tree (`:androidApp:dependencies`) has no network, analytics or crash-reporting libraries.
  - The merged debug and release app manifests have no `<uses-permission>`, and `verifyManifestPermissions` passes. Only the androidTest APK's own manifest has one, `REORDER_TASKS`, which comes from androidx.test and is not in the app.
  - The release `lib/` holds only `arm64-v8a` and `armeabi-v7a`.
  - `releaseRuntimeClasspath` and `debugRuntimeClasspath` hold only androidx/Compose/JetBrains libraries, kotlinx, SQLDelight, `com.microsoft.onnxruntime:onnxruntime-android:1.28.0` (with `org.jetbrains:annotations`), and the empty `com.google.guava:listenablefuture:1.0` marker. Nothing matches okhttp, retrofit, ktor, cronet, grpc, firebase, gms/play-services, crashlytics, sentry, bugsnag, appcenter, analytics or telemetry.
- [x] Check the coverage of the new common code (`:core` ocr, `ImportSession`) at 80% or more by test cases.
  - The project has no coverage tool (no Kover or JaCoCo), so every branch was mapped to the test cases that reach it.
  - `:core` ocr: every branch of `LineBrightness` (odd/even median, `k`, outward rounding, clipping, empty, non-finite and empty-image null), `PixelRect` (`boundingQuad` incl. empty and odd input, `offsetY`), `VerticalTiling` (single tile, the 2.5× limit, empty image, multi-tile coverage, a short last tile, ownership in overlaps and at edges) and `OcrPageBuilder` (normalisation, clamping, every invalid-box case, order, confidence clamping and NaN, brightness with, without and on scaled pixels, empty image) is reached by `LineBrightnessTest`, `LineBrightnessFixtureTest`, `VerticalTilingTest` and `OcrPageBuilderTest`: 100%.
  - `ImportSession`: two branches had no test, so `ImportSessionTest` gained two: a failing `delivered` stream becomes one `RECOGNITION_FAILED` outcome (`aFailingDeliveryStreamIsReportedOnce`), and `cancel`/`pick`/`pickAgain` do nothing on a finished import (`cancelDoesNothingOnceFinished`). 18 tests, which pass on the iOS and Android host targets. Every branch is now covered except the defensive `catch` around `CashbackImport.entries`, which the parser never reaches (2 of about 85 executable lines). `ScreenshotInbox`: 100% (`ScreenshotInboxTest`).

### Task 13: Update documentation

- [ ] Write `docs/ocr.md`:
  - the engines and their settings;
  - the reference identification, with the model table (name, URL, SHA-256, size, licence) and how the files enter the repo (`fetch-paddle-models.sh`, `ocr-models.lock`, `verifyOcrModels`);
  - the result of the no-classifier check;
  - pre- and post-processing on both platforms, tiling and the decode limits;
  - brightness and its tolerances (0.0001 on the shared same-pixel samples, 0.02 for Android decoding, 0.001 for iOS decoding);
  - measured accuracy, any unreached entries, and timing per screenshot on the emulator and the simulator, with an explanation of anything over 10 s;
  - APK sizes before and after, by ABI;
  - how to run the OCR tests, including `tools/android/connected-api26.sh`, the API 26 AVD it selects and the commands to create an equivalent one.
- [ ] Update `docs/ui.md`: the new source contract, `ImportSession`, progress and cancel, the too-many limit, the replace confirmation, the save blockers, the duplicate markers, recovering reads, `navigateFrom`, `RouteText`, the bank month, the midnight refresh, and the Android instrumented tests.
- [ ] Update `docs/parser-input.md`: the `.import.json` fixtures, the `.pixels.json` samples and how `fixturegen pixels` writes them, and the shared `LineBrightness`.
- [ ] Update `README.md`: the import feature, the test commands (the emulator and the simulator), and the third-party notices.

## Post-Completion

- Manual acceptance on the API 26 emulator and the iOS simulator:
  - tap import and pick each of the three real screenshots, one bank at a time;
  - check the categories and percentages;
  - check that the dimmed rows of `rows-selectable` arrive unchecked;
  - save and see them on the overview.
- On Android 13 or later, check that the Photo Picker is used. On API 26, check the fallback picker with a selection of more than 10 images.
