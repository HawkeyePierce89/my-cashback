# my-cashback

My Cashback is a Kotlin Multiplatform app for Android and iOS that will read a bank's cashback categories from screenshots. The project so far contains:

- an Android app and an iOS app that both open a Compose Multiplatform placeholder screen showing "My Cashback";
- a pure Kotlin core that turns the OCR passes over the screenshots of one import into canonical cashback categories, using a built-in category dictionary, and picks the import month;
- a developer tool, outside the app build, that regenerates the real OCR test fixtures.

The apps do not run OCR yet and need no network access.

## Module layout

| Path | What it is |
|---|---|
| `core/` | `:core`, pure Kotlin Multiplatform (`jvm`, `iosArm64`, `iosSimulatorArm64`). Its only dependency is kotlinx-datetime: no Android, Compose or iOS code. Its packages are:<br>- `ws.karmanov.mycashback.core.importing`: the public entry point `CashbackImport.entries`, which turns the pages of one import into the confirmation-screen list;<br>- `ws.karmanov.mycashback.core.parser`: the screenshot parser (internal, apart from the input model, `Percent` and `categoryKey`);<br>- `ws.karmanov.mycashback.core.category`: the versioned category dictionary and the normaliser;<br>- `ws.karmanov.mycashback.core.month`: the import month logic. |
| `core/fixtures/` | Test fixtures: `real/` has three screenshots, their Apple Vision and PaddleOCR outputs and the expected entries; `synthetic/` has hand-written layout cases; `imports/` has hand-written multi-page imports with their expected confirmation-screen entries. A Gradle task embeds them into the common tests, so the JVM and the iOS simulator run the same tests. |
| `shared/` | `:shared`, the Compose Multiplatform UI (`App()`). It is an Android KMP library plus the static iOS framework `Shared`, and it exposes `:core` as an `api` dependency. |
| `androidApp/` | `:androidApp`, the Android application (`ws.karmanov.mycashback`, minSdk 26, targetSdk 37). Its single activity shows `App()`. |
| `iosApp/` | The Xcode project for the SwiftUI app (bundle id `ws.karmanov.mycashback`, iOS 16.0+). It hosts `MainViewController()` from `Shared`. The project is committed, so you do not need xcodegen. |
| `tools/fixtures/` | The fixture generator: `fixturegen.swift` (Apple Vision and brightness annotation), a PaddleOCR Docker image and `generate.sh`. |
| `docs/` | Documentation:<br>- [Parser input](docs/parser-input.md): the OCR input model (coordinate convention, conversion from Apple Vision and PaddleOCR, brightness), how names are read, and the fixture file formats;<br>- [Category dictionary](docs/categories.md): the dictionary structure, the rules for changing it, and the normaliser;<br>- [Import pipeline](docs/import.md): `CashbackImport.entries` and the `ImportedEntry` fields. |

`:androidApp` consumes the `jvm` variant of `:core` directly. The `:core` Android-target fallback was not needed.

Pinned versions are in `gradle/libs.versions.toml`: Kotlin 2.5.0, Compose Multiplatform 1.13.0, AGP 9.5.3 and the Gradle 9.9.4 wrapper.

## Prerequisites

- JDK 17–25. The JBR bundled with Android Studio works; point `JAVA_HOME` at it, for example:

  ```sh
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  ```

- The Android SDK with platform `android-37.2`, set through `ANDROID_HOME` or `sdk.dir` in `local.properties`.
- Xcode with an iOS simulator runtime, for the iOS app and the iOS tests. The simulator tests run on an "iPhone 17" by default. To use another device, pass `-PiosSimulatorDevice="<device name>"` or set that property in `~/.gradle/gradle.properties`.
- For the fixture tool only: Xcode command-line tools (`swiftc`), and Docker for the PaddleOCR half.

## Build the Android app

```sh
./gradlew :androidApp:assembleDebug
```

The APK is written to `androidApp/build/outputs/apk/debug/`. To install it on a running emulator or connected device, run `./gradlew :androidApp:installDebug`.

## Build and run the iOS app on the simulator

Open `iosApp/iosApp.xcodeproj` in Xcode, choose an iOS simulator and press Run. A build phase runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`. If `JAVA_HOME` is unset, which is normal for a build started from the Xcode GUI, it falls back to the Android Studio JBR.

To do the same from the command line:

```sh
UDID=<the simulator UDID from `xcrun simctl list devices available`>
xcrun simctl boot "$UDID"
open -a Simulator
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator \
  -destination "platform=iOS Simulator,id=$UDID" \
  -derivedDataPath ~/Library/Developer/Xcode/DerivedData/mycashback build
xcrun simctl install "$UDID" ~/Library/Developer/Xcode/DerivedData/mycashback/Build/Products/Debug-iphonesimulator/iosApp.app
xcrun simctl launch "$UDID" ws.karmanov.mycashback
```

Keep the derived data path outside the repository, so that Spotlight does not index the built `.app` inside the working tree.

The app is built for `arm64` only (Apple silicon simulators), because `:shared` has no `iosX64` target.

## Run the tests

```sh
./gradlew :core:allTests :shared:allTests
```

This runs the common tests on the JVM (or the Android host for `:shared`) and on the iOS simulator. The `:core` tests cover:

- the parser and every real and synthetic fixture;
- the category dictionary validation (unique ids, no alias shared by two categories, the required merges and separations) and the normaliser;
- the import pipeline: every `imports/` fixture, and the real screenshots of both engines mapped to canonical categories;
- the import month logic.

The project has no linter or coverage tool.

## Regenerate the OCR fixtures

```sh
tools/fixtures/generate.sh vision   # Apple Vision; needs only Xcode on macOS; deterministic
tools/fixtures/generate.sh paddle   # PaddleOCR v5 Cyrillic in Docker
tools/fixtures/generate.sh all      # both (the default)
```

For each `core/fixtures/real/<shot>.jpg`, the tool rewrites `<shot>.vision.json` and `<shot>.paddle.json`. It never touches the hand-written `*.expected.json` files. Vision output is byte-identical between runs, so `git diff --exit-code core/fixtures` after a `vision` run checks that regeneration is reproducible. The PaddleOCR half needs Docker, and like every mode it also needs Xcode on macOS, because `fixturegen` annotates its output. The first image build also needs network access to download the pinned packages and the Cyrillic PP-OCRv5 model. After that, the container runs with `--network none`. Intermediate files go to the git-ignored `tools/fixtures/.out/`.

See [Parser input](docs/parser-input.md) for the fixture format and how each engine's output is converted.

## License

See [LICENSE](LICENSE).
