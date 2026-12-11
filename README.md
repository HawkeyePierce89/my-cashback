# my-cashback

My Cashback is a Kotlin Multiplatform app for Android and iOS that keeps track of the cashback categories banks give each month, and will read them from screenshots. The project so far contains:

- an Android app and an iOS app that share one Compose Multiplatform UI: the month overview with search, the banks list and the bank screen, the manual rule editor, and the import confirmation screen (see [App screens](docs/ui.md));
- a pure Kotlin core that turns the OCR passes over the screenshots of one import into canonical cashback categories, using a built-in category dictionary, and picks the import month;
- a local SQLite store for banks and their monthly cashback rules, which enforces the month rules and builds the cashback overview of a month;
- a developer tool, outside the app build, that regenerates the real OCR test fixtures.

The apps do not run OCR yet, so the import entry point is hidden and rules are entered by hand. The import confirmation is complete and tested with real OCR fixtures; the next stage adds the platform screenshot sources. The apps need no network access.

The interface is in Russian only. The one exception is the launcher name "My Cashback" (Android `app_name`, iOS `CFBundleDisplayName`): it is the brand name and stays as it is.

## Module layout

| Path | What it is |
|---|---|
| `core/` | `:core`, pure Kotlin Multiplatform (`jvm`, `iosArm64`, `iosSimulatorArm64`). Its only dependency is kotlinx-datetime: no Android, Compose or iOS code. Its packages are:<br>- `ws.karmanov.mycashback.core.importing`: the public entry point `CashbackImport.entries`, which turns the pages of one import into the confirmation-screen list;<br>- `ws.karmanov.mycashback.core.parser`: the screenshot parser (internal, apart from the input model, `Percent` and `categoryKey`);<br>- `ws.karmanov.mycashback.core.category`: the versioned category dictionary and the normaliser;<br>- `ws.karmanov.mycashback.core.month`: the import month logic. |
| `core/fixtures/` | Test fixtures: `real/` has three screenshots, their Apple Vision and PaddleOCR outputs and the expected entries; `synthetic/` has hand-written layout cases; `imports/` has hand-written multi-page imports with their expected confirmation-screen entries. A Gradle task embeds them into the common tests, so the JVM and the iOS simulator run the same tests. |
| `data/` | `:data`, local storage in Kotlin Multiplatform (`android`, `iosArm64`, `iosSimulatorArm64`), package `ws.karmanov.mycashback.data`. It keeps banks and their monthly cashback rules in SQLite through SQLDelight, enforces the month rules and exposes the month overview as a `Flow`, all through one class, `CashbackStore`. It depends on `:core` (`api`) and has no Compose. The schema is in `data/src/commonMain/sqldelight/`, together with the committed schema file `databases/1.db`. See [Local storage](docs/storage.md). |
| `shared/` | `:shared`, the app itself in Compose Multiplatform (package `ws.karmanov.mycashback.ui`): every screen, a plain-Kotlin state holder for each, navigation, the Material 3 theme and the Russian string resources. The root is `App(container: AppContainer)`. It is an Android KMP library plus the static iOS framework `Shared`, and it exposes `:core` and `:data` as `api` dependencies. See [App screens](docs/ui.md). |
| `androidApp/` | `:androidApp`, the Android application (`ws.karmanov.mycashback`, minSdk 26, targetSdk 37). `MyCashbackApplication` holds one `AppContainer` per process, with the store from `createCashbackStore(this)`. The single activity draws edge to edge and shows `App(container)`. |
| `iosApp/` | The Xcode project for the SwiftUI app (bundle id `ws.karmanov.mycashback`, iOS 16.0+). It hosts `MainViewController()` from `Shared`, which builds the container with `createIosAppContainer()`. The project is committed, so you do not need xcodegen. |
| `tools/fixtures/` | The fixture generator: `fixturegen.swift` (Apple Vision and brightness annotation), a PaddleOCR Docker image and `generate.sh`. |
| `docs/` | Documentation:<br>- [Parser input](docs/parser-input.md): the OCR input model (coordinate convention, conversion from Apple Vision and PaddleOCR, brightness), how names are read, and the fixture file formats;<br>- [Category dictionary](docs/categories.md): the dictionary structure, the rules for changing it, and the normaliser;<br>- [Import pipeline](docs/import.md): `CashbackImport.entries` and the `ImportedEntry` fields;<br>- [Local storage](docs/storage.md): the `CashbackStore` API (reads, writes, rule edits, the import contract), `CategoryCatalog`, the schema, the database location, the month rules, bank recency, the overview and how to add a migration;<br>- [App screens](docs/ui.md): the screens, navigation and back handling, the state holders, the session and the foreground cleanup, the string resources, the `ScreenshotSource` contract and the UI tests. |

`:androidApp` consumes the `jvm` variant of `:core` directly. The `:core` Android-target fallback was not needed.

Pinned versions are in `gradle/libs.versions.toml`: Kotlin 2.5.0, Compose Multiplatform 1.13.0, AGP 9.5.3, SQLDelight 2.4.1 and the Gradle 9.9.4 wrapper.

## Dependencies added for storage

None of these does networking.

| Dependency | Where | Why |
|---|---|---|
| SQLDelight Gradle plugin (`app.cash.sqldelight`) | `:data` build | Generates the schema and the typed queries, and verifies the migrations against the committed schema files. |
| `app.cash.sqldelight:android-driver` | `:data` androidMain | The Android SQLite driver. It brings in `androidx.sqlite`. |
| `app.cash.sqldelight:native-driver` | `:data` iosMain | The iOS SQLite driver, over the system `libsqlite3`. It brings in touchlab `sqliter` and `stately`. |
| `app.cash.sqldelight:coroutines-extensions` | `:data` commonMain | Exposes queries as `Flow`, so the bank list and the overview re-emit after every change. |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | `:data`, `:shared` commonMain | Suspend functions, `Flow` and the store dispatcher. Pinned explicitly, because coroutines-extensions builds on it. |
| `app.cash.sqldelight:sqlite-driver` | `:data`, `:shared` androidHostTest only | The JDBC SQLite driver that runs the common `:data` tests on the host, in memory or on a temporary file. It is never packaged into the APK. |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | `:data`, `:shared` commonTest only | `runTest` and test dispatchers for the suspend and `Flow` tests. |
| `org.robolectric:robolectric` | `:data` androidHostTest only | Test-only. It provides an Android `Context` and Android's SQLite on the host, so that `AndroidFactoryTest` can call the real `createCashbackStore(context)` and open the schema through `AndroidSqliteDriver` with its foreign-key callback. The application comes from `RuntimeEnvironment.getApplication()`, so `androidx.test` is not added. At test time Robolectric downloads its `android-all` runtime jar from Maven Central; that is the only network access, and it happens in the test build, never in the app. |

## Dependencies added for the screens

None of these does networking. The versions of the four Compose library families are the ones the Compose Multiplatform 1.13.0 release notes pair with it (material3 1.13.0, lifecycle 2.11.0, navigation 2.10.0), so one Compose version is resolved.

| Dependency | Where | Why |
|---|---|---|
| `org.jetbrains.compose.material3:material3` | `:shared` commonMain | Material 3 components, light and dark color schemes, and 48 dp minimum touch targets. |
| `org.jetbrains.compose.components:components-resources` | `:shared` commonMain | The shared `strings.xml` and the generated `Res` accessors. On Android, the KMP library target packages Compose resources only when Android resources are enabled, so `:shared` sets `androidResources { enable = true }` in `kotlin { android { … } }`. Without it the APK has no strings, and every `stringResource` call fails at run time. |
| `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose` | `:shared` commonMain | Keeps each screen's state holder alive across Android configuration changes (rotation, a dark mode switch), so the editor and confirmation input survive, and clears it when the user leaves the screen. |
| `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose` | `:shared` commonMain | `LifecycleStartEffect` at the root: one foreground signal on both platforms for the past-month cleanup and the current-month refresh. |
| `org.jetbrains.androidx.navigation:navigation-compose` | `:shared` commonMain | The back stack with type-safe routes, Android system and predictive back, and a `ViewModelStore` per entry. Its routes are `@Serializable`, so `:shared` applies the Kotlin serialization plugin; `kotlinx-serialization-core` comes with navigation. |
| `org.jetbrains.compose.ui:ui-test` | `:shared` iosTest only | `runComposeUiTest` for the Compose UI tests on the iOS simulator. |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | `:shared` commonTest only | Parses the embedded real OCR fixtures for the end-to-end import tests. |
| `app.cash.sqldelight:sqlite-driver`, `app.cash.sqldelight:native-driver` | `:shared` androidHostTest and iosTest | In-memory stores for the `:shared` common tests, built the same way as in `:data`. Nothing more is packaged into the app than `:data` already ships. |

Robolectric and `androidx.test` are not added to `:shared`, and neither are `lifecycle-process`, Koin, Voyager, Decompose, Turbine, or any image or OCR library. The fixture embedding task, `GenerateTestFixtures`, moved to `buildSrc`, so `:core` and `:shared` share it.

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

The SQLDelight native driver in `:data` needs the system SQLite. `Shared` is a static framework, so the app links it: both build configurations of the `iosApp` target have `-lsqlite3` in `OTHER_LDFLAGS`, after `-framework Shared`. If you create another app or extension target that embeds `Shared`, add the same flag. `:shared` passes `-lsqlite3` to its own test executables with `linkerOpts`.

The app is built for `arm64` only (Apple silicon simulators), because `:shared` has no `iosX64` target.

## Run the tests

```sh
./gradlew allTests
```

This runs every module's tests: the common tests of `:core` on the JVM, those of `:data` and `:shared` on the Android host, and all of them on the iOS simulator. The Compose UI tests of `:shared` are iOS-only and run on the simulator as part of the same command. It also runs two build checks:

- `:data:verifySqlDelightMigration`, which checks the committed schema files and migrations;
- `:shared:verifyNoHardcodedText`, which fails the build when a main-source `.kt` file in `:shared` contains Cyrillic text or passes a string literal straight to `Text(` or `contentDescription =`. All app text belongs in `shared/src/commonMain/composeResources/values/strings.xml`. `check` runs it as well.

The `:core` tests cover:

- the parser and every real and synthetic fixture;
- the category dictionary validation (unique ids, no alias shared by two categories, the required merges and separations) and the normaliser;
- the import pipeline: every `imports/` fixture, and the real screenshots of both engines mapped to canonical categories;
- the import month logic.

The `:data` tests cover:

- the schema, its constraints and the schema version, lazy opening on the store dispatcher, and reopening a database file;
- banks: name matching, renames, deletes and the recency order, with its persistent counter;
- month validation, `bankHasRules`, `deletePastMonths` and `monthsWithRules`;
- saving imports (the `ConfirmedEntry` contract) and manual rules, including the rollback of a failed write;
- rule edits through `replaceRule`, including a replaced destination and the rollback of a failed edit;
- the reads for the screens and their re-emission, and category search and resolution (`CategoryCatalog`);
- the overview: grouping, ordering, best offers, search, the skipping of unreadable stored percents, and re-emission after every kind of change;
- the Android wiring (`AndroidFactoryTest`), which runs the real Android factory and `AndroidSqliteDriver` under Robolectric.

The `:data` common tests run on the JDBC SQLite driver on the host and on the native driver on the simulator.

The `:shared` common tests run on the Android host and the iOS simulator, against in-memory stores and a fake clock. They cover:

- every screen's state holder: the overview (month switching and fallback, search debounce, the hint, the empty state), the banks list and the bank screen, the editor fields and the rule editor (suggestions, the month default, validation, the replacement notice, drafts across a month change), and the import confirmation (rows, the replace warning, saving only the checked rows, the leave confirmation);
- the session's past-month cleanup across month and year boundaries;
- the end-to-end import from the real OCR fixtures of both engines, from pages to the overview;
- the message mapping and the formatting of percents and months.

The Compose UI tests (`AppShellUiTest`, `MainPathsUiTest`) run only on the iOS simulator. They drive the real `App(container)` through the main paths. `StoreWiringTest` checks that the real iOS container opens the database lazily. The Android host runs no Compose UI tests. See [App screens](docs/ui.md#tests).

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
