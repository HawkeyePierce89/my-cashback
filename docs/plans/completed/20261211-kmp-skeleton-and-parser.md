# KMP project skeleton and cashback screenshot parser (stage 1)

## Overview

Set up a Kotlin Multiplatform project in which the Android and iOS apps build and open a Compose Multiplatform placeholder screen showing "My Cashback". Add a pure Kotlin core that:

1. turns one OCR pass over a screenshot (lines with boxes, confidence and brightness) into cashback entries, and
2. picks the import month.

The core is tested on the JVM and on an iOS simulator target against six real OCR fixtures (3 screenshots × Apple Vision / PaddleOCR v5 Cyrillic) and a set of hand-written synthetic fixtures. A developer tool outside the app build regenerates the real fixtures.

## Context

- Repository state: only `README.md` and `LICENSE` are tracked. Everything else is new.
- Sample screenshots, as observed:
  - photo_1 is a dark list. Each row reads "N% Name" on one line, with an icon on the left and an info icon on the right.
  - photo_2 is a 2-column tile grid. Each tile has "5% Name" under an image. It also has the heading "Ваши категории в декабре" and the button "Условия начисления".
  - photo_3 is a dark list with dimmed (unselected) rows. It has "premium" badges, a "tutu" logo, the caption "Только по кредитной карте" under "2% Все покупки", and checkboxes.
- Spike results (re-run during planning with the `ocr-spike` Docker image). PaddleOCR v5 with the Cyrillic model reads every line with case noise only, for example "КАфЕ И РЕСТОРАНЫ", "1% ВСЕ поКупки" and "Только по кредитной карте=". The doubled letter "ИсКкусство" came from the eslav model, not the Cyrillic one. So a case-, ё- and punctuation-insensitive key is enough for the Cyrillic fixtures. Badge spelling: "premim".
- Spike scripts (starting point only, not a dependency): `/private/tmp/claude-501/s/726426542298/scratchpad/ocr/{vision.swift,run2.py,Dockerfile}`. The spike uses `rapidocr` with `LangRec.CYRILLIC`, `OCRVersion.PPOCRV5` and `ModelType.MOBILE`.
- Toolchain on this machine:
  - JDK 25 is the Android Studio JBR, available through `JAVA_HOME`. `/usr/bin/java` with no `JAVA_HOME` fails.
  - Xcode 27.2 with iOS 26.x/27.1 simulator runtimes.
  - Android SDK platforms up to android-37.0 and build-tools 37.0.0.
  - Docker, and xcodegen in Homebrew.
- Versions to pin (latest stable found during planning; re-check at implementation and pin whatever is current and mutually compatible):

  | Component | Version |
  |---|---|
  | Kotlin | 2.5.0 |
  | Compose Multiplatform | 1.13.0 |
  | Android Gradle Plugin | 9.5.0 |
  | Gradle | latest stable 9.x that meets AGP 9.5's minimum, per the AGP compatibility table |

## Architecture decisions

- **Three Gradle modules plus an Xcode project:**
  - `:core` is pure Kotlin Multiplatform with targets `jvm`, `iosArm64` and `iosSimulatorArm64`. It has no Android, iOS, Compose or OCR dependency. Putting the parser and month logic in their own module makes "no platform dependency" a compile-time guarantee, and the JVM tests stay fast.
  - `:shared` holds the Compose Multiplatform UI (the placeholder `App()` composable and `MainViewController()` for iOS). It uses the AGP 9 `com.android.kotlin.multiplatform.library` plugin, exports `:core` as `api`, and builds the static `Shared` framework for iOS.
  - `:androidApp` is a `com.android.application` module with one `ComponentActivity` that calls `App()`.
  - `iosApp/` is a SwiftUI app that hosts `MainViewController()`. Its build phase runs `:shared:embedAndSignAppleFrameworkForXcode`.
  - The Android side consumes `:core`'s `jvm` variant through KGP's jvm/androidJvm compatibility rule. Task 2 verifies this resolution explicitly. If it fails, the fallback is to add the Android KMP library target to `:core`, and the use of the fallback is recorded in the README module-layout section and in the task result.
- **Identifiers:**
  - Application id and bundle id: `ws.karmanov.mycashback`. Display name: "My Cashback".
  - minSdk 26; compileSdk and targetSdk 37. iOS deployment target 16.0.
  - Packages: `ws.karmanov.mycashback.core.parser`, `ws.karmanov.mycashback.core.month`, `ws.karmanov.mycashback.ui`.
- **JDK:** Gradle runs on any JDK from 17 to 25 and is verified with JDK 25 (the Android Studio JBR). Bytecode targets Java 17:
  - `:core`'s jvm target sets both Kotlin `jvmTarget` 17 and Java `sourceCompatibility`/`targetCompatibility` 17, so its outgoing `org.gradle.jvm.version` attribute is 17 even when Gradle itself runs on JDK 25 (otherwise the attribute would follow the running JDK and an Android consumer could reject the variant).
  - Android modules use `compileOptions` 17 and `jvmTarget` 17.
  - There is no toolchain auto-provisioning, so no foojay plugin.
  - The Xcode build-phase script falls back to `/Applications/Android Studio.app/Contents/jbr/Contents/Home` when `JAVA_HOME` is unset, because builds started from the Xcode GUI do not inherit it.
- **Dependencies, each with its reason:**
  - Kotlin Multiplatform plugin and the Compose compiler plugin: required for the KMP and Compose stack.
  - Compose Multiplatform plugin with `runtime`, `foundation` and `ui`: required for the shared UI. Material3 is left out until real screens need it.
  - AGP (`application` and `kotlin.multiplatform.library`): required for Android.
  - `androidx.activity:activity-compose`: needed for `setContent` in the Android activity.
  - `kotlin("test")` in `commonTest` of `:core` and `:shared`: provides the common `@Test` annotation and assertions, wired to JUnit on the JVM and to the native test runner on the iOS simulator. Test-only, part of the Kotlin distribution.
  - `kotlinx-datetime` in `:core` commonMain: provides `LocalDate` and `YearMonth`, with exact calendar arithmetic (month lengths, leap years, December rollover), and the storage stage will reuse these types. It is pure Kotlin with no network use.
  - `kotlinx-serialization-json` and the serialization plugin, in `:core` commonTest only: used to parse fixture JSON in tests. Production code is not annotated.
  - Nothing else: no analytics, crash reporting, coverage, lint or network libraries.
- **Coordinate convention:** every box is axis-aligned and normalised to [0, 1] relative to the image width and height.
  - The origin is the top-left corner, x grows to the right and y grows down: `Box(left, top, right, bottom)`.
  - Converting from Vision (normalised, bottom-left origin): `top = 1 - maxY`.
  - Converting from PaddleOCR (pixel quadrilateral): take the bounding rectangle of the quadrilateral and divide by the image size.
  - The parser does its geometry in pixel space (normalised value × image size), so distances are isotropic.
- **Brightness definition:** brightness is the contrast of the text against its own box background, in [0, 1].
  - Compute the luminance Y = 0.2126R + 0.7152G + 0.0722B on 0..1 for every pixel in the box.
  - The background is the median Y of the box.
  - The text pixels are the 20% of pixels whose |Y − background| is largest.
  - brightness = the mean |Y − background| over those text pixels.
  - Higher means more prominent. This makes dimmed rows the low group on both dark themes (grey on black) and light themes (pale on white).
  - The value is nullable. It is documented in `docs/parser-input.md` so that the later platform layers reproduce it.
- **Parser pipeline:**
  1. Sanitise the input: drop lines with blank text, non-finite values or degenerate boxes, and clamp boxes to [0, 1].
  2. Normalise the text: trim and collapse whitespace.
  3. Find percentages. A percentage is an optional whole word "до" (case-insensitive) followed by optional spaces, a complete numeric token, optional spaces, then `%`.
     - A complete numeric token is one or more digits, optionally followed by `.` or `,` and one or more digits. It must not be preceded by a digit, or by a `.`/`,` that itself follows a digit. So no suffix of a longer number is ever taken: "1.125%" yields 1.125 (never 125 or 25), "2025%" yields the token 2025, which is then rejected by the range check (never 25), and "1.2.3%" yields nothing.
     - Accepted values lie in (0, 100], checked exactly on the digits.
     - `Percent` is a value class holding the canonical decimal string: `.` as separator, no leading zeros in the integer part, trailing fractional zeros removed. It keeps every decimal actually recognised ("1,125" → "1.125"), and equality is exact ("1.50" equals "1.5").
  4. Split lines into segments:
     - A line with no percentage is one segment.
     - A line with exactly one percentage is one segment.
     - A line with two or more percentages (two tiles merged by OCR, "5% Такси 5% Кафе и рестораны") is split into one segment per percentage. If the text before the first percentage has at least two letters, names precede their percentages and each segment ends at its percentage. Otherwise names follow their percentages and each segment runs from its percentage to the next one.
     - A split segment gets a box that is a horizontal slice of the line box, proportional to its character offsets, and inherits the line's brightness and confidence.
     - No entry name ever contains a percentage.
  5. Classify each segment:
     - A segment with a percentage and at least 2 letters left after removing the percentage is a self-contained entry ("5% ТВ" and "ЖД 3%" are valid).
       - Its display name is the remainder after removing the percentage, plus only those separator characters adjacent to the removed percentage: dash `-`, en dash `–`, em dash `—`, colon `:`, bullet `•`, middle dot `·`, and whitespace.
       - All other punctuation stays in the displayed name ("Связь, Интернет и ТВ" keeps its comma) and is normalised only in the comparison key.
     - A segment with a percentage and no name is a bare percentage.
     - Any other segment is a standalone name candidate unless it is noise. Noise means:
       - fewer than 3 letters (icon fragments; the 3-letter minimum applies to standalone name candidates only);
       - a badge or logo word: Latin-only words within edit distance 2 of "premium", and "tutu";
       - a heading, button or caption from a small documented phrase list (prefixes such as "ваши категории", "категории", "условия", "подробнее", "только по", "кроме").
  6. Derive column regions before any pairing, so that no pairing shape can cross a tile boundary:
     - The input lines here are self-contained entries, bare percentages and name candidates; noise is already removed.
     - First mark pairable names. A standalone name candidate is pairable when at least one bare percentage satisfies a step-7 shape with it (same row, or vertical stack in either direction), evaluated over the whole page without regions. The shape predicates are shared with step 7, not duplicated.
     - A gutter is a vertical strip at least one median line height wide, computed over the whole page. No percentage-bearing line and no pairable name candidate may cross it. At most max(2, 10% of the input lines) other lines may cross it; only name candidates with no pairable percentage (a heading or button spanning the grid) count toward that tolerance. This prevents a strip that passes through two stacked tile names but misses the shorter percentages below them from becoming a gutter.
     - The bands are the x-ranges between gutters. Walk the bands left to right, merging each band into the current region until the region holds both a name (a candidate or a self-contained entry) and a percentage (bare or self-contained). Then close the region and start a new one. Trailing bands that never complete join the last region. Only lines that can pair count: a name candidate counts when it is pairable, a bare percentage when it satisfies a step-7 shape with some name candidate, so stray text never closes a region early.
     - Single rows of side-by-side tiles: the walk is also run for each tile order (name first, percentage first). In such a walk a band holding only the second kind of line cannot open a region (bands holding only lines that cannot pair open nothing, so a region opens at its first occupied band), and an incomplete tail is a region of its own; these regions pair nothing. The order whose walk closes more regions wins, unless the plain walk closes more than either. When both orders close equally many regions but partition the bands differently (a line missing in an edge tile of any row, or in the middle of two tiles, reads the same mirrored), the order whose closed regions keep their lines closer together in total wins (the horizontal distance between consecutive bands holding countable lines, so a band of stray lines between them widens it), since a tile's own lines sit closer together than a neighbour's; the totals must differ by at least half a line height. Otherwise the reading is ambiguous: the bands are split wherever either order splits them, so no line is paired across a boundary that either reading draws. When both orders give the same partition, the plain walk is kept.
     - Effect: a list with names on the left and percentages on the right is one region. A tile grid gives one region per column, both for stacked tiles and for tiles with the name and the percentage side by side, and every pairable name lies inside its column's region.
     - A line that crosses a region boundary belongs to no region and is never paired; by construction this can only be a name candidate with no pairable percentage.
  7. Pair geometrically, inside one region only. Each name candidate and each bare percentage is used at most once.
     - Same row, first. A bare percentage and a name candidate whose boxes overlap vertically by at least 50% of the smaller height pair in either horizontal order (name left of percent, or percent left of name, as when OCR splits "5% Такси" into two lines). Pairs are taken globally by the smallest horizontal gap.
     - Vertical stack, next, among the remaining lines. Two boxes may stack when they overlap horizontally, or their left edges are aligned within one line height, and the vertical gap is at most 1.5 line heights.
     - The stacking direction is decided once per page. Build a matching for name-above-percent and another for percent-above-name, each greedy by the smallest vertical gap with one use per line. Keep the direction with more pairs; if the counts are equal, keep the one with the smaller total gap; if both are equal, keep name-above-percent. Only that direction's pairs are used. This resolves an evenly spaced list where a bare percentage is equally close to the name above and the name below.
     - Unpaired name candidates and unpaired bare percentages are dropped, and that is how geometry removes headings, buttons and captions.
  8. Flag the base rate: the entry's key matches a documented set (все покупки, на все, на все покупки, остальные покупки, все остальное, все остальные покупки, прочие покупки, любые покупки).
  9. Mark selection.
     - Take each entry's brightness: the mean over its lines that have a value. If any entry lacks brightness, or there are fewer than 2 entries, every entry is selected.
     - Otherwise sort the values and split at the largest gap. There are two groups when that gap is at least 0.15 and also larger than the spread inside each group. Entries in the low group are not selected.
  10. Sort into reading order. The anchor is the top-left of the entry's combined box. Rows are clustered when anchor tops lie within half the median line height of each other. Rows run top to bottom, and entries within a row run left to right.
  11. Remove duplicates. Identity is `(key, percent)` only: the first entry in reading order is kept together with its flags (`upTo`, `selected`, `baseRate`, display name), and later entries with the same identity are dropped.

  `mergeImports(List<List<CashbackEntry>>)` concatenates the pages in order and applies the same `(key, percent)` rule, keeping the first entry. Nothing throws. Odd input yields an empty list or a partial result.
- **Entry model:** `CashbackEntry(name, key, percent: Percent, upTo: Boolean, selected: Boolean, baseRate: Boolean)`.
- **Comparison key:** lowercase, ё→е, every non-letter/non-digit becomes a space, then collapse and trim. For example, "КАфе и РеСТОраНы" → "кафе и рестораны".
- **Month logic:**
  - Signature: `importMonthChoice(today: LocalDate, bankHasCurrentMonthCategories: Boolean): ImportMonthChoice(default: YearMonth, choices: List<YearMonth>)`.
  - `choices` is always [current, next].
  - The default is the next month when `daysInMonth - day + 1 <= 10` and the bank already has categories for the current month. This boundary is documented in KDoc: 31-day months switch from the 22nd, 30-day months from the 21st, a 28-day February from the 19th and a 29-day February from the 20th.
- **Fixtures:**
  - Layout:
    - `core/fixtures/real/<shot>.jpg`
    - `<shot>.vision.json` and `<shot>.paddle.json`: generated, input only.
    - `<shot>.expected.json`: hand-written and shared by both engines, so regenerating never overwrites expectations.
    - `core/fixtures/synthetic/<case>.json`: input and expected in one file.
  - Shot names: `rows-dark` (photo_1), `tiles-2col` (photo_2), `rows-selectable` (photo_3).
  - Input JSON fields:
    - `engine`, `image {width, height}`
    - `lines[] {text, box {left, top, right, bottom}, confidence, brightness|null}`
  - Expected JSON fields: `entries[] {name, percent: "1.5", upTo, selected, baseRate}`.
  - Vision fixtures compare names exactly. PaddleOCR fixtures compare names by key.
  - Fixture loading: a Gradle task in `:core` embeds every fixture JSON into a generated commonTest Kotlin source (an escaped string per file, built in chunks below the 64 KB constant limit). This works the same on the JVM and on the iOS simulator without file I/O.
- **Fixture tool** (`tools/fixtures/`, outside the Gradle build):
  - `fixturegen.swift` runs with `swift` from Xcode. It has two modes:
    - `vision <image>`: VNRecognizeTextRequest with accurate recognition, ru-RU and en-US.
    - `annotate <image> <raw.json>`: adds brightness, using the single shared implementation, to the Vision output and to the PaddleOCR output.
  - Output is deterministic:
    - box coordinates, brightness and confidence are rounded to four decimals and always written with exactly four decimals;
    - keys appear in a fixed order;
    - lines appear in engine output order;
    - the file ends with a trailing newline.

    So regenerating the Vision fixtures on this machine is byte-identical.
  - `paddle/Dockerfile` and `paddle/paddle_ocr.py` use pinned `rapidocr`, `onnxruntime` and `pillow`, the PP-OCRv5 Cyrillic mobile model baked in at image build time, and output pixel quadrilaterals converted to normalised boxes.
  - `generate.sh [vision|paddle|all]`:
    - writes `<shot>.<engine>.json` for every `core/fixtures/real/*.jpg`;
    - `vision` needs only Xcode;
    - `paddle` needs Docker, plus network on the first image build.

## Development Approach

- **Testing approach:** regular for the skeleton tasks (1–3); TDD for the core logic (4, 5, 7, 8).
- Complete each task fully before moving to the next.
- Shared test command: `./gradlew :core:allTests`. It runs `jvmTest` and `iosSimulatorArm64Test`. The simulator device is configurable through a Gradle property, with a default of an iPhone available under Xcode 27.2.
- No coverage tool is added (minimal dependencies). Instead, every rule in "Parser behaviour" and "Import month logic" maps to at least one named test, and the verification task checks that mapping.
- Code, identifiers, comments and commits are in English. Russian appears only in UI strings and test data.
- Never commit build output, `local.properties` or Xcode user data. Never touch the originals in the main checkout.
- **CRITICAL: every task MUST include new/updated tests**
- **CRITICAL: all tests must pass before starting next task**

## Implementation Steps

### Task 1: Gradle skeleton and the :core module

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat`, `.gitignore`
- Create: `core/build.gradle.kts`, `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/CoreInfo.kt` (temporary smoke symbol, removed in Task 4), `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/SmokeTest.kt`

- [x] confirm the current stable versions of Kotlin, Compose Multiplatform, AGP, Gradle, kotlinx-datetime, kotlinx-serialization and activity-compose, and pin them in `libs.versions.toml`
- [x] generate the Gradle wrapper and write the root settings and build files:
  - plugins are declared with `apply false`;
  - `settings.gradle.kts` includes only `:core`, because Gradle 9 fails on included projects whose directories do not exist;
  - `:shared` and `:androidApp` are added to settings in Task 2.
- [x] `.gitignore`: `.gradle/`, `build/`, `.kotlin/`, `local.properties`, `.idea/`, `*.iml`, `.DS_Store`, `xcuserdata/`, `DerivedData/`, `*.xcuserstate`, `tools/fixtures/.out/`
- [x] create `:core`:
  - targets `jvm`, `iosArm64` and `iosSimulatorArm64`;
  - Kotlin `jvmTarget` 17 and Java `sourceCompatibility`/`targetCompatibility` 17 for the jvm target;
  - `kotlin("test")` in commonTest (its only dependency for now);
  - the simulator test device set through a Gradle property.
- [x] write a trivial common smoke test
- [x] run `./gradlew :core:outgoingVariants` with `JAVA_HOME` set to the JDK 25 JBR and confirm that `jvmApiElements` and `jvmRuntimeElements` carry `org.gradle.jvm.version = 17`
- [x] run `./gradlew :core:allTests` with `JAVA_HOME` set to the JDK 25 JBR; it must pass on the JVM and on the iOS simulator

### Task 2: Compose shared UI and the Android app

**Files:**
- Create: `shared/build.gradle.kts`, `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/App.kt`, `shared/src/iosMain/kotlin/ws/karmanov/mycashback/ui/MainViewController.kt`
- Create: `androidApp/build.gradle.kts`, `androidApp/src/main/AndroidManifest.xml`, `androidApp/src/main/kotlin/ws/karmanov/mycashback/MainActivity.kt`, `androidApp/src/main/res/values/strings.xml`
- Modify: `settings.gradle.kts` (include `:shared` and `:androidApp`), `gradle/libs.versions.toml`

- [x] create `:shared`:
  - KMP with `com.android.kotlin.multiplatform.library` (namespace `ws.karmanov.mycashback.shared`, minSdk 26), `iosArm64` and `iosSimulatorArm64`
  - static framework `Shared`
  - Compose runtime, foundation and ui
  - `api(project(":core"))`
  - `kotlin("test")` in commonTest
- [x] `App()`: a full-screen centred "My Cashback" text on a plain background; `MainViewController()` wraps it in `ComposeUIViewController`
- [x] create `:androidApp`:
  - applicationId `ws.karmanov.mycashback`, minSdk 26, compileSdk and targetSdk 37, `compileOptions` and `jvmTarget` 17
  - result: compileSdk is API 37 with minor level 2 (`android-37.2`) in both `:androidApp` and `:shared`, because the Compose 1.13.0 AARs require compiling against 37.1 or later; targetSdk stays 37
  - label "My Cashback"
  - one launcher activity calling `setContent { App() }`
  - no INTERNET permission
- [x] add a common test in `:shared` checking that the app title constant is "My Cashback" (keeps the module under test without a UI test framework)
- [x] run `./gradlew :androidApp:dependencyInsight --configuration debugRuntimeClasspath --dependency :core` and confirm that `:core` resolves to its jvm variant without the fallback. If resolution fails, apply the fallback (Android KMP library target on `:core`), and record in the task result and the README module-layout notes that the fallback was needed.
  - result: `:core` resolves to `jvmRuntimeElements` (`org.gradle.jvm.version` 17, platform type jvm for requested androidJvm); the fallback was not needed
- [x] run `./gradlew :androidApp:assembleDebug` and `./gradlew :core:allTests :shared:allTests`; both must pass
- [x] check that `:androidApp:dependencies` shows no network, analytics or crash-reporting libraries

### Task 3: iOS app

**Files:**
- Create: `iosApp/iosApp.xcodeproj/**` (generated once with xcodegen, then committed; xcodegen is not needed to build), `iosApp/iosApp/iOSApp.swift`, `iosApp/iosApp/ContentView.swift`, `iosApp/iosApp/Info.plist`

- [x] SwiftUI app:
  - `ContentView` wraps `MainViewControllerKt.MainViewController()` through `UIViewControllerRepresentable`
  - bundle id `ws.karmanov.mycashback`, display name "My Cashback", deployment target iOS 16.0
- [x] add a run-script phase that calls `./gradlew :shared:embedAndSignAppleFrameworkForXcode`, falling back to the Android Studio JBR when `JAVA_HOME` is unset; set the framework search paths and link `Shared`
- [x] build from the command line: `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build`; it must succeed
  - result: succeeds, also with `JAVA_HOME` unset (the script falls back to the JBR). The target sets `ARCHS = arm64` because `:shared` has no `iosX64` target, and `ENABLE_USER_SCRIPT_SANDBOXING = NO` so the Gradle phase can write outside the sandbox. The xcodegen spec was used once and not kept
- [x] run `./gradlew :core:allTests`; it must still pass

### Task 4: Import month logic

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/month/ImportMonth.kt`
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/month/ImportMonthTest.kt`
- Modify: `core/build.gradle.kts`, `gradle/libs.versions.toml` (add kotlinx-datetime); delete `CoreInfo.kt` and `SmokeTest.kt`

- [x] write the tests first:
  - choices are always [current, next]
  - the default is the current month when the bank has no categories, even on the last day
  - 31-day month: day 21 → current, day 22 → next
  - 30-day month: day 20 → current, day 21 → next
  - February 2027 (28 days): day 18 → current, day 19 → next
  - February 2028 (29 days): day 19 → current, day 20 → next
  - December 2026, day 31 → default 2027-01, choices [2026-12, 2027-01]
  - December, early in the month → choices still roll over to January
- [x] implement `importMonthChoice` and `ImportMonthChoice`, with the boundary rule stated in KDoc
- [x] run `./gradlew :core:allTests`; it must pass

### Task 5: Parser input model, percentages, segments, names and noise

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/OcrInput.kt` (`OcrPage`, `OcrLine`, `Box`, with KDoc stating the coordinate convention and the brightness definition)
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackEntry.kt` (`CashbackEntry`, `Percent`)
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/PercentMatcher.kt`
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CategoryKey.kt`
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/LineClassifier.kt` (segment splitting; self-contained, bare percentage, name candidate, noise)
- Create: `docs/parser-input.md`
- Create: tests `PercentMatcherTest.kt`, `CategoryKeyTest.kt`, `LineClassifierTest.kt`

- [x] write the tests first:
  - percentage formats:
    - "5%", "5 %", "1,5%", "1.5%", "до 7%", "до 7 %", "ДО 7%"
    - percentage at the start, end and middle of a line
    - "до" only as a whole word
  - exact values:
    - "1,5" → "1.5"
    - three decimals: "1,125%" → "1.125" and "0.375%" → "0.375"
    - "1.50%" equals "1.5"
  - complete tokens only:
    - "1.125%" never yields 125 or 25
    - "2025%" yields no percentage (not 25)
    - "1.2.3%" yields no percentage
  - upTo flag
  - rejection of "0%", "150%", "100.5%" and text without "%"
  - multiple percentages in one line, both orders:
    - "5% Такси 5% Кафе и рестораны" → two self-contained segments, "Такси" and "Кафе и рестораны"
    - "Такси 5% Кафе и рестораны 3%" → "Такси" 5 and "Кафе и рестораны" 3
    - no resulting name contains a digit followed by "%"
    - segment boxes are ordered left to right inside the line box
  - short names in self-contained lines: "5% ТВ" and "ЖД 3%" are entries; a standalone "ТВ" line is noise
  - display names:
    - "Связь, Интернет и ТВ 5%" keeps its comma
    - "Такси — 5%" → "Такси"
    - "5% – Аптеки" → "Аптеки"
    - "Кафе: 5%" → "Кафе"
    - "5% • Отели" → "Отели"
    - trimming and whitespace collapse
  - key equality:
    - "КАфе и РеСТОраНы" vs "Кафе и рестораны"
    - "Всё" vs "все"
    - "Связь, Интернет и ТВ" vs "связь интернет и тв"
    - trailing "=" ignored
  - noise classification:
    - fragments of 1–2 characters
    - "premim", "premium", "PREMIUM", "prernium"
    - "tutu"
    - "Ваши категории в декабре" and "Ваши категории"
    - "Условия начисления"
    - "Только по кредитной карте"
    - category names such as "Такси" and "Отели" are not noise
- [x] implement the model, `PercentMatcher`, `Percent`, `categoryKey()` and `LineClassifier` as designed
- [x] input sanitisation for NaN, infinity, negative or degenerate boxes, out-of-range values, blank text and a zero image size; add a test that random and degenerate input never throws
- [x] write `docs/parser-input.md`: coordinate convention, Vision and PaddleOCR conversion formulas, brightness algorithm, fixture JSON format including the four-decimal rounding
- [x] run `./gradlew :core:allTests`; it must pass

### Task 6: Fixture tool, real screenshots and generated fixtures

**Files:**
- Create: `tools/fixtures/fixturegen.swift`, `tools/fixtures/paddle/Dockerfile`, `tools/fixtures/paddle/paddle_ocr.py`, `tools/fixtures/generate.sh`
- Create: `core/fixtures/real/{rows-dark,tiles-2col,rows-selectable}.jpg` (copied, not moved, from `/Users/antonkarmanov/git/my-cashback/photo_{1,2,3}_2026-12-11_02-45-25.jpg`)
- Create: `core/fixtures/real/*.vision.json`, `core/fixtures/real/*.paddle.json` (generated), `core/fixtures/real/*.expected.json` (hand-written from the ticket)
- Modify: `core/build.gradle.kts`:
  - the `generateTestFixtures` task that embeds `core/fixtures/**/*.json` into a generated commonTest source dir;
  - the serialization plugin;
  - kotlinx-serialization-json in commonTest.
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/fixtures/FixtureModel.kt` (serializable test DTOs and mapping to `OcrPage`), `FixtureFormatTest.kt`

- [x] copy the three screenshots with `cp`, then verify that the originals' checksums are unchanged
- [x] `fixturegen.swift`:
  - `vision` mode with box conversion to the top-left convention
  - `annotate` mode computing brightness per the documented algorithm with CoreGraphics
  - deterministic output: four-decimal rounding of boxes, brightness and confidence, fixed key order, engine line order, trailing newline
- [x] PaddleOCR container:
  - pinned rapidocr and onnxruntime
  - Cyrillic PP-OCRv5 mobile model downloaded at build time
  - outputs text, confidence and normalised bounding rectangles
- [x] `generate.sh vision|paddle|all`: writes each fixture through `annotate`, with intermediate files in the ignored `tools/fixtures/.out/`
- [x] run `tools/fixtures/generate.sh all`, then run `tools/fixtures/generate.sh vision` a second time and confirm `git diff --exit-code` over the Vision fixtures is empty (byte-identical regeneration)
- [x] commit the six fixtures; write the three `expected.json` files exactly as listed in the ticket
- [x] `FixtureFormatTest`:
  - every fixture file parses
  - boxes lie in [0, 1] with left < right and top < bottom
  - each real shot has both engines and an expected file
  - brightness is present in the real fixtures
  - numeric values in the real fixtures have at most four decimals
- [x] run `./gradlew :core:allTests`; it must pass

### Task 7: Column regions, geometric pairing, base rate, order, duplicates and synthetic layout fixtures

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/ColumnRegions.kt`, `LinePairing.kt`, `BaseRate.kt`, `CashbackParser.kt` (public `parse(page: OcrPage): List<CashbackEntry>` and `mergeImports(...)`; selection fixed to `true` until Task 8)
- Create: `core/fixtures/synthetic/`:
  - `one-line-name-first.json`
  - `separate-percent-right.json`: name on the left, percentage as a separate line on the right of the same row
  - `separate-percent-left.json`: percentage as a separate line on the left of the name in the same row, as when OCR splits "5% Такси"
  - `stacked-name-above.json`: at least four categories, evenly spaced rows, so every bare percentage is equally close to the name above and the name below
  - `stacked-percent-above.json`: at least four categories, evenly spaced in the same way
  - `tiles-3col.json`
  - `tiles-2x2-wide-names.json`: a 2-column × 2-row stacked tile grid whose names are wider than their percentages, so that a strip through both names of a column misses every percentage
  - `tiles-missing-name.json`: a grid of 2 columns × exactly 2 rows whose tiles hold the name and the percentage side by side. One tile's name is missing, and the neighbouring tile's name satisfies the same-row rule with the orphan percentage at a smaller gap than its own percentage. It also holds two full-width lines that are not noise-filtered and have no pairable percentage (more than 1.5 line heights from any percentage), so exactly two lines cross the gutter and the tolerance of two crossing lines is exercised.
  - `tiles-missing-percent.json`: the same 2 × 2 tile shape and the same two full-width non-pairable lines, with one tile's percentage missing, and the neighbouring tile's percentage closer to the orphan name than that tile's own name is.
  - `fractional-and-up-to.json`: includes "1,5%", "до 7 %" and a three-decimal value
  - `no-categories.json`
  - `noise-mix.json`: a stacked layout with a heading above, a caption below, badges and fragments
  - `duplicates.json`:
    - same name with the same percentage twice
    - same name with different percentages
    - same name and percentage where only the first occurrence has "до"
- Create: tests `ColumnRegionsTest.kt`, `LinePairingTest.kt`, `BaseRateTest.kt`, `CashbackParserTest.kt`, `SyntheticFixturesTest.kt`

- [x] write the synthetic fixtures and their tests first. The tile fixtures place a neighbouring tile's percentage or name closer by raw distance than the tile's own counterpart, to prove that tiles never cross-pair. The two adversarial tile fixtures must yield only the complete tiles' entries, with no cross-tile entry.
- [x] region tests:
  - a names-left/percentages-right list → one region
  - 2-column and 3-column stacked tile grids → one region per column
  - side-by-side tiles → one region per tile column
  - a full-width heading or button crossing the gutter does not merge the columns and is never paired
  - a 2-column × 2-row stacked tile grid with names wider than their percentages (`tiles-2x2-wide-names.json`) → exactly one region per column, and every name lies inside its column's region (no gutter through the names)
  - a strip that misses every percentage but crosses two pairable name candidates is not a gutter, even though two crossings are within the tolerance
  - pairability is evaluated without regions: a name whose only pairable percentage belongs to the neighbouring tile is still protected from gutters
  - two non-pairable full-width lines crossing the gutter keep the gutter (tolerance max(2, 10%)); a third such line on a small page removes it
  - `tiles-missing-name.json` and `tiles-missing-percent.json` each produce one region per column with exactly two crossing lines
- [x] implement column regions as designed, including the pairable-name pre-pass that reuses the step-7 shape predicates from `LinePairing.kt`
- [x] implement pairing as designed:
  - same-row pairing in either horizontal order, inside one region
  - stacked pairing with one direction per page (more pairs, then the smaller total gap, then name-above), inside one region
  - each name and each percentage used at most once
- [x] pairing tests:
  - evenly spaced lists in both directions pair every row correctly
  - a page mixing a heading with stacked rows still picks the right direction
  - a percentage never pairs across a region boundary in either shape
- [x] multi-percentage line tests through `parse`: "5% Такси 5% Кафе и рестораны" and "Такси 5% Кафе и рестораны 3%" each yield two entries in reading order, and no name contains a percentage
- [x] short-name tests through `parse`: "5% ТВ" and "ЖД 3%" yield entries
- [x] implement base-rate detection, reading-order sorting, `(key, percent)` duplicate removal (first entry and its flags win) and `mergeImports` with the same rule
- [x] base-rate tests:
  - base rate: "Все покупки", "ВСЕ поКупки", "На всё", "Остальные покупки", "Всё остальное", "На все покупки"
  - not a base rate: "Все для дома"
- [x] order tests: rows top to bottom, then left to right within a row, including 2-column and 3-column grids
- [x] duplicate tests, in `parse` and in `mergeImports`:
  - "до 5% Такси" followed by "5% Такси" → one entry with `upTo = true`
  - the reverse order → one entry with `upTo = false`
  - different percentages for the same name are both kept in screen order
- [x] merge tests: two overlapping pages collapse the overlap; different percentages for the same name are both kept in page order
- [x] empty page and no-categories page → empty list
- [x] real-fixture test, partial: names and percentages match in order for all six fixtures (selection is checked in Task 8)
- [x] run `./gradlew :core:allTests`; it must pass

### Task 8: Selected and unselected detection and full real-fixture acceptance

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/SelectionClassifier.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackParser.kt`
- Create: `core/fixtures/synthetic/light-theme-selection.json` (dark selected text with high contrast and pale unselected text with low contrast, on a white background), `core/fixtures/synthetic/dark-theme-single-group.json`
- Create: tests `SelectionClassifierTest.kt`, `RealFixturesTest.kt`

- [x] write the tests first:
  - two separated groups → the low group is not selected
  - a single tight group → all selected
  - brightness absent on all lines, or on some → all selected
  - a single entry → selected
  - light-theme fixture
  - unselected entries are never dropped
- [x] implement the largest-gap split with documented thresholds, and wire it into `parse`
- [x] `RealFixturesTest`, for all six fixtures:
  - exact entry list: name (exact for Vision, by key for PaddleOCR), percent, upTo, selected and baseRate, in order
  - `rows-selectable` must yield "Все покупки 1" selected and "Все покупки 2" not selected, both as base rates
- [x] tune thresholds only through documented constants; every synthetic fixture must still pass
- [x] run `./gradlew :core:allTests`; it must pass

### Task 9: Verify acceptance criteria

- [x] run `./gradlew :core:allTests :shared:allTests`; JVM and iOS simulator tests must pass
  - result: `:core` 128 tests on the JVM and 128 on the iOS simulator; `:shared` 1 Android host test and 1 iOS simulator test; no failures
- [x] run `./gradlew :androidApp:assembleDebug :androidApp:lintDebug` (AGP's built-in lint; no new tool)
  - result: both succeed; lint reports 0 errors and 2 warnings, left as they are for the placeholder app: `MissingApplicationIcon` (there is no launcher icon yet) and `DataExtractionRules` (`allowBackup="false"` without data-extraction rules)
- [x] run the `xcodebuild` simulator build command from Task 3
  - result: `** BUILD SUCCEEDED **`
- [x] iOS launch check:
  - resolve the UDID of the simulator device used for tests (the device name from the Gradle property) with `xcrun simctl list devices available`, and keep it as `$UDID`
  - boot it with `xcrun simctl boot "$UDID"` (an "already booted" result is fine)
  - build the app for that device with `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator -destination "platform=iOS Simulator,id=$UDID" -derivedDataPath iosApp/build build` (default ad-hoc simulator signing, no team)
  - install it with `xcrun simctl install "$UDID" <path to the built .app under iosApp/build/Build/Products/Debug-iphonesimulator/>`
  - launch it with `xcrun simctl launch "$UDID" ws.karmanov.mycashback`
  - after about 5 seconds, confirm that the process is still running (`xcrun simctl spawn "$UDID" launchctl list` shows a PID for `ws.karmanov.mycashback`)
  - save a screenshot with `xcrun simctl io "$UDID" screenshot /tmp/mycashback-ios.png` (outside the repository), view it, and confirm that "My Cashback" is visible
  - result: three "iPhone 17" devices exist (iOS 26.1, 26.2, 26.5); the check used the iOS 26.5 one. A local hook refuses a derived data path inside the repository, because Spotlight would index the built `.app`, so the build used `~/Library/Developer/Xcode/DerivedData/mycashback-launch-check` (outside the repository) instead. Build, install and launch succeeded; the process was still running after the wait (launchctl showed a PID); the screenshot shows "My Cashback" centred on a white background. The simulator was shut down afterwards
- [x] Android launch check:
  - list AVDs with `$ANDROID_HOME/emulator/emulator -list-avds` and devices with `adb devices`
  - if an AVD or device is available:
    - start the emulator headless if needed and wait for `sys.boot_completed`
    - `adb install -r` the debug APK
    - `adb shell am start -W -n ws.karmanov.mycashback/.MainActivity`
    - after about 5 seconds, confirm that `adb shell pidof ws.karmanov.mycashback` is non-empty
    - save `adb exec-out screencap -p > /tmp/mycashback-android.png`, view it, and confirm that "My Cashback" is visible
    - stop any emulator this step started
  - if no AVD or device is available, state that explicitly in the task result; only that half stays as a manual check in Post-Completion
  - result: AVD `Medium_Phone_API_36.1` started headless and booted. Install and `am start -W` succeeded (cold start); `pidof` returned a PID after 5 seconds; the screenshot shows "My Cashback" centred. The emulator was stopped afterwards. No manual Android check remains
- [x] check that `:core` has no Android, Compose or iOS imports or dependencies (`./gradlew :core:dependencies` plus a grep over `core/src/commonMain`)
  - result: `core/src/commonMain` imports only `kotlin.*` and `kotlinx.datetime.*`. Every :core configuration resolves only Kotlin stdlib/test/tooling artifacts, kotlinx-datetime, kotlinx-serialization (tests) and JUnit (jvm tests); none is Android, Compose or iOS. The only `:shared` entry is in the plugin-internal `swiftPMDependenciesForLockFilesMetadataClasspath`, which lists every project in the build, so it is not a :core dependency
- [x] check that every rule in the ticket's "Parser behaviour" and "Import month logic" has at least one named test, and list the mapping in the PR summary
  - result: every rule has at least one test. The mapping for the PR summary, using the rule numbering in Architecture decisions:
    - 1 sanitisation: `LineClassifierTest.sanitise*`, `zeroOrNegativeImageSizeYieldsNothing`, `randomAndDegenerateInputNeverThrows`, `CashbackParserTest.randomPagesNeverThrow`
    - 2 text normalisation: `LineClassifierTest.sanitiseConvertsToPixelSpaceAndNormalisesText`, `displayNameIsTrimmedAndWhitespaceCollapsed`
    - 3 percentages: `PercentMatcherTest.*` (formats, `до` as a whole word, exact decimals, complete tokens only, range, several per line, canonical `Percent`)
    - 4 segments: `LineClassifierTest.names{Following,Preceding}PercentagesSplit*`, `splitNamesNeverContainAPercentage`, `splitSegmentBoxesAreOrderedSlicesOfTheLineBox`, `splitSegmentsInheritBrightnessAndConfidence`, `CashbackParserTest.lineWith*YieldsTwoEntriesInReadingOrder`
    - 5 classification, display names and noise: `LineClassifierTest.selfContainedLine*`, `barePercentageHasNoName`, `displayName*`, `shortNamesInSelfContainedLinesAreEntries`, `standaloneShortNameIsNoise`, `fragmentsOfOneOrTwoCharactersAreNoise`, `badgesAndLogosAreNoise`, `headingsButtonsAndCaptionsAreNoise`, `categoryNamesAreNotNoise`, `CashbackParserTest.shortNamesInSelfContainedLinesYieldEntries`
    - comparison key: `CategoryKeyTest.*`, `LineClassifierTest.entryKeyIsTheCategoryKeyOfTheName`
    - 6 column regions: `ColumnRegionsTest.*` (list, stacked and side-by-side grids, wide names, pairable-name protection, pairability without regions, crossing tolerance), `SyntheticFixturesTest.adversarialTileFixturesYieldOnlyTheCompleteTiles`
    - 7 pairing: `LinePairingTest.*` (shape predicates, same row in both orders, one direction per page, single use, no cross-region pairs), `CashbackParserTest.unpairedLinesAreDropped`
    - 8 base rate: `BaseRateTest.*`
    - 9 selection: `SelectionClassifierTest.*`, `RealFixturesTest.rowsSelectableSeparatesTheTwoBaseRatesBySelection`
    - 10 reading order: `CashbackParserTest.singleColumnRunsTopToBottomWhateverTheEngineOrder`, `twoColumnGridRunsRowByRowThenLeftToRight`, `threeColumnGridRunsRowByRowThenLeftToRight`, `pairedEntriesAreOrderedByTheirCombinedBox`
    - 11 duplicates and `mergeImports`: `CashbackParserTest.duplicate*`, `differentPercentagesForTheSameNameAreBothKeptInScreenOrder`, `merge*`, `emptyPagesYieldNoEntries`, `SelectionClassifierTest.aDuplicateKeepsTheSelectionOfItsFirstOccurrence`
    - whole-pipeline acceptance: `RealFixturesTest.*` (six real fixtures), `SyntheticFixturesTest.*`, `FixtureFormatTest.*`
    - import month logic: `ImportMonthTest.*` (choices always [current, next], no categories means current, the 31/30/28/29-day boundaries, December rollover)
- [x] run `tools/fixtures/generate.sh vision`, then `git diff --exit-code core/fixtures`; the diff must be empty
  - result: exit 0, so regeneration is byte-identical
- [x] run `git status` and `git ls-files`:
  - no build output is tracked (including `iosApp/build/`)
  - the `.jpg` files exist only under `core/fixtures/real/`
  - the originals in the main checkout are unchanged
  - result: the working tree is clean; no build, `.gradle`, `.kotlin`, DerivedData, xcuserdata or `local.properties` paths are tracked; the only tracked `.jpg` files are the three under `core/fixtures/real/`. The originals in the main checkout are still untracked there, and their SHA-1 checksums match the committed copies (photo_1 = rows-dark, photo_2 = tiles-2col, photo_3 = rows-selectable)

### Task 10: Update documentation

- [x] README:
  - project overview and module layout, including whether the `:core` Android fallback was needed (Task 2)
  - prerequisites: JDK 17–25 (Android Studio JBR works; set `JAVA_HOME`), Android SDK through `ANDROID_HOME` or `local.properties`, Xcode
  - how to build the Android app
  - how to build and run the iOS app on the simulator
  - the single test command
  - the fixture tool: one command for Vision, which is deterministic; the PaddleOCR half needs Docker, and network on the first image build
  - result: README covers all of the above; it records that the `:core` Android fallback was not needed, and the iOS command-line run keeps the derived data path outside the repository
- [x] link `docs/parser-input.md` from the README
- [x] no AGENTS.md or CLAUDE.md exists; nothing to update

## Post-Completion

- Manual check, only if Task 9 found no Android AVD or device: launch the Android app on an emulator or device and confirm the "My Cashback" placeholder screen. (Not needed: Task 9 ran this check on the `Medium_Phone_API_36.1` emulator.)
- Optionally change the application id and bundle id if `ws.karmanov.mycashback` is not final.
