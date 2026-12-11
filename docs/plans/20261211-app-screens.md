# The app screens (stage 4)

## Overview

This stage replaces the `:shared` placeholder with the real app, written in shared Compose Multiplatform code on top of `CashbackStore`. The screens are:

- the overview (the start screen), with search, a month switch, a hint for banks without rules and an empty state;
- the banks list and the bank screen (rename, delete, and the bank's rules for a month);
- the manual rule editor (add and edit);
- the import confirmation screen, fed by a new `ScreenshotSource` abstraction. The next stage implements that abstraction per platform. In this stage the apps get no implementation, so the import entry point is hidden, and fixture-backed tests cover the flow.

`:data` gets these changes:

- the overview crash fix carried over from stage 3;
- the read operations the screens need;
- an atomic rule edit;
- category search and resolution that the store and the UI share;
- a new import persistence contract that keeps OCR provenance separate from the edited category.

Each screen has a plain-Kotlin state holder with no Compose code, tested in common tests against an in-memory store with a fake clock. Compose UI tests drive the main paths on the iOS simulator.

## Context

- `:core` (pure KMP; no changes in this stage):
  - `CashbackImport.entries(pages)` produces `ImportedEntry` values with `categoryId`, `displayName`, `recognizedName`, `key`, `percent`, `upTo`, `selected`, `baseRate` and `match`;
  - `CategoryNormalizer.normalize` returns a `NormalizedName` with a `MatchKind` of `EXACT`, `TOLERANT` or `UNKNOWN`;
  - `CategoryDictionary.categories` and `CategoryDictionary.BASE_RATE_ID`;
  - `Percent.parse` accepts a comma or a dot and the range `(0, 100]`;
  - `importMonthChoice(today, bankHasCurrentMonthCategories)`;
  - `OcrPage`, `OcrLine` and `Box`.
- `:data` (`data/src/commonMain/kotlin/ws/karmanov/mycashback/data/`):
  - `CashbackStore.kt`:
    - `banks()`, `renameBank`, `deleteBank`, `saveImport(bankName, month, currentMonth, entries: List<ImportedEntry>)`, `saveManualRule(..., CategoryChoice, ...)`, `deleteRule`, `bankHasRules`, `deletePastMonths`, `monthsWithRules` (suspend) and `overview(month, query)`;
    - the `internal` constructor `CashbackStore(openDriver, dispatcher)`;
    - the `writeForBank` and `rejectingTransaction` helpers.
  - `Overview.kt`: `buildOverview`, `foldSearch`, and `OverviewRow.toRule()`, which throws `error("Stored percent is not canonical")`.
  - `NewRule.kt`: `ImportedEntry.toNewRule()` (its identity comes from the OCR `key`), `CategoryChoice.toNewRule()` (free text goes through `CategoryNormalizer.normalize(collapseWhitespace(text))`) and `collapseByIdentity`.
  - `StoreTypes.kt`: `BankId`, `RuleId`, `Bank`, `RuleSource`, `CategoryChoice`, `StoreResult` and `StoreError`.
  - `CashbackRule.sq`, `Bank.sq` and `RecencyCounter.sq`.
  - `data/src/commonTest/.../TestStore.kt` builds the in-memory test store. It also defines a test DTO named `StoredRule` (id, identity, categoryId, displayName, recognizedName, raw percent string, upTo, baseRate, source) and the `rules(bank, month)` helper that returns it; `SaveImportTest` and `ManualRuleTest` assert on it. The name clashes with the new public `StoredRule` (Task 3). The test drivers are JDBC in `androidHostTest` and `NativeSqliteDriver` in memory in `iosTest`.
- `:shared`:
  - `shared/build.gradle.kts` currently depends on Compose runtime, foundation and ui. Its `kotlin { android { ... } }` block (the AGP KMP library target) does not enable Android resources;
  - `ui/App.kt` holds the placeholder (`APP_TITLE`, `warmUpStore`);
  - `iosMain/.../MainViewController.kt`;
  - the tests `AppTitleTest` and `iosTest/StoreWiringTest`.
- The apps:
  - `androidApp/.../MyCashbackApplication.kt` holds one store per process, and `MainActivity.kt` calls `setContent { App(store) }`. The manifest theme is `Theme.Material.Light.NoActionBar`, and there are no permissions;
  - the launcher name "My Cashback" is in `androidApp/src/main/res/values/strings.xml` (`app_name`) and in `iosApp/iosApp/Info.plist` (`CFBundleDisplayName`);
  - `iosApp/iosApp/ContentView.swift` hosts `MainViewController()` with `.ignoresSafeArea()`.
- Fixtures: `core/fixtures/real/*.{vision,paddle}.json`. The `GenerateTestFixtures` task in `core/build.gradle.kts` embeds them into the `:core` common tests as `EmbeddedFixtures`, and `core/src/commonTest/.../fixtures/FixtureModel.kt` parses them.
- Build and test:
  - `JAVA_HOME` must point to the Android Studio JBR;
  - `./gradlew allTests` runs the tests on the Android host and the iOS simulator ("iPhone 17");
  - the project has no linter and no coverage tool.

### New dependencies and the reason for each

None of these does networking. The verification task checks the resolved graphs.

- **`org.jetbrains.compose.material3:material3`** (`:shared` commonMain): Material 3 components, light and dark color schemes, and 48 dp minimum touch targets. The ticket expects it.
- **`org.jetbrains.compose.components:components-resources`** (`:shared` commonMain): the shared `strings.xml` and the generated `Res` accessors. The ticket expects it. On Android, the KMP library target packages Compose resources only when Android resources are enabled, so `:shared` sets `androidResources { enable = true }` inside `kotlin { android { ... } }`.
- **`org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose`** (`:shared` commonMain):
  - it keeps each screen's state holder alive across Android configuration changes (rotation, dark mode switch), which preserves the editor and confirmation input;
  - it scopes each holder to its navigation entry, so the holder is cleared when the user leaves the screen.
- **`org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose`** (`:shared` commonMain): the root `LifecycleStartEffect` gives one foreground signal on both platforms (Android Activity start, iOS app foreground) for the past-month cleanup and the current-month refresh. `androidx.lifecycle:lifecycle-process` is not added.
- **`org.jetbrains.androidx.navigation:navigation-compose`** (`:shared` commonMain). It gives:
  - a back stack with type-safe routes;
  - Android system back and the back gesture, predictive back included;
  - a `ViewModelStore` per entry, which a hand-rolled stack would have to re-implement.

  Its routes are `@Serializable`, so `:shared` applies the existing `kotlinSerialization` plugin. `kotlinx-serialization-core` already comes in transitively with navigation.
- Versions for these four library families: use the versions that the Compose Multiplatform 1.13.0 release notes pair with it. Check with `./gradlew :shared:dependencies` that no second Compose version is resolved.
- **`org.jetbrains.compose.ui:ui-test`** (`:shared` iosTest only): `runComposeUiTest` for the Compose UI tests on the iOS simulator.
- **`kotlinx-serialization-json`** (`:shared` commonTest only; already in the catalog): parses the embedded real OCR fixtures for the end-to-end import test.
- **`app.cash.sqldelight:sqlite-driver`** (`:shared` androidHostTest only) and **`app.cash.sqldelight:native-driver`** (`:shared` iosTest): in-memory stores for the `:shared` common tests, the same way `:data` builds its test store. Neither is packaged into the app beyond what `:data` already ships.
- **Not added:**
  - Robolectric or `androidx.test` in `:shared`;
  - `lifecycle-process`, Koin, Voyager, Decompose and Turbine;
  - any image or OCR library.

## Architecture decisions

### Layers

- **`:data` owns every operation the screens need**: reads, writes, category search and category resolution. The screens contain no SQL and no parsing.
- **`:shared` state holders**:
  - each is a plain Kotlin class with this shape: `class OverviewHolder(store, session, scope: CoroutineScope)`, exposing `state: StateFlow<OverviewState>` and intent methods;
  - holders have no Compose and no `ViewModel` imports;
  - one generic `HolderViewModel<T>(create: (CoroutineScope) -> T)` wraps a holder for navigation and passes it `viewModelScope`;
  - tests build the holders directly with a `TestScope`.
- **Messages**:
  - holders never produce text; they emit `UiMessage` values (a sealed type);
  - one composable `messageText(UiMessage)` maps each value to a string resource through an exhaustive `when`;
  - `StoreError.toUiMessage()` covers every `StoreError` subtype, so adding a new error is a compile error until it is mapped;
  - holders also catch unexpected exceptions from store calls and flows and emit `UiMessage.StorageFailure`, so nothing crashes.

### Clock and session

- `AppClock` (`fun interface AppClock { fun today(): LocalDate }`) is the only date source. `SystemAppClock` uses `Clock.System.todayIn(TimeZone.currentSystemDefault())`, and no other code reads the system clock. Tests use a `FakeClock` (implementing `AppClock`) with a mutable date.
- `AppSession(store, clock, scope)`:
  - it holds `today: StateFlow<LocalDate>` and `currentMonth: StateFlow<YearMonth>`;
  - it also holds `cleanedMonth: StateFlow<YearMonth?>`, the completion signal: the month for which `deletePastMonths` last finished successfully;
  - `onForeground()` refreshes the date first and publishes the new `currentMonth`, then calls `store.deletePastMonths(currentMonth)`, and only after that call returns successfully sets `cleanedMonth` to that month. A failed cleanup emits `UiMessage.StorageFailure` and leaves `cleanedMonth` unchanged;
  - consumers that only need the month (month expiry, overview fallback) observe `currentMonth`; consumers that need to know what cleanup deleted (the editor's re-check of the edited rule) wait until `cleanedMonth == currentMonth`;
  - the App root calls it from `LifecycleStartEffect`, which covers the app start and each return to the foreground;
  - it is idempotent, so the extra start after a rotation does nothing.

### App container

- `AppContainer(store, clock, screenshotSource: ScreenshotSource?)` holds `AppSession` and `PendingImports`.
- `PendingImports` is an in-memory map from an import id to `List<ImportedEntry>`. The confirmation route carries only the id.
- Android creates the container in `MyCashbackApplication`, so it survives Activity recreation. iOS creates it in `MainViewController()`.
- `App(container)` replaces `App(store)`.

### Navigation

These are the routes:

- `Overview`;
- `Banks`;
- `BankDetail(bankId)`;
- `RuleEditor(ruleId?, bankName?, month?)`;
- `ImportConfirmation(importId)`.

Back behaviour:

- Every screen except the overview has a top-bar back arrow, which is the guaranteed back path on iOS.
- The iOS edge-swipe back gesture is enabled if Compose Multiplatform 1.13 supports it for the hosting controller.
- Android back comes from navigation-compose.
- The rule editor and the confirmation screen route every back path through one holder action. The top-bar back arrow, the Android system back button and gesture, and the iOS edge-swipe (through `BackHandler`) all call `holder.requestLeave()`:
  - without changes, the holder emits `Leave` at once;
  - with changes (`dirty`), it sets `confirmLeave = true` and the screen shows a discard dialog. `confirmLeave()` emits `Leave` and `cancelLeave()` clears the flag;
  - the screen pops the back stack only when it receives `Leave`, so a dirty editor or confirmation never discards input without asking on either platform.

After a successful import save, the app pops to the overview and asks it to show the saved month, through `AppContainer.requestOverviewMonth(month)`, which the overview holder consumes.

### Screenshot source

These types go in `shared/src/commonMain/.../ui/importing/ScreenshotSource.kt`:

```kotlin
interface ScreenshotSource {
    /** Lets the user pick one or more screenshots and returns their OCR pages. */
    suspend fun pickScreenshots(): ScreenshotResult
    /** Pages delivered from outside the app (the future share target), one list per import. */
    val deliveredPages: Flow<List<OcrPage>>
}
sealed interface ScreenshotResult {
    data class Pages(val pages: List<OcrPage>) : ScreenshotResult
    data object Cancelled : ScreenshotResult
    data class Failed(val reason: ScreenshotFailure) : ScreenshotResult
}
enum class ScreenshotFailure { IMAGE_UNREADABLE, RECOGNITION_FAILED }
```

- The failure reason is an enum, so the UI can show a Russian message for it.
- `ImportLauncher` is the plain-Kotlin logic of the flow:
   1. pick;
   2. run `CashbackImport.entries`;
   3. go to the "nothing recognised" outcome when the list is empty, otherwise store the entries in `PendingImports` and navigate to the confirmation.
- `deliveredPages` is collected at the root and follows the same path.
- With a null source, "Добавить" opens the manual editor directly. With a source, the user chooses between import and manual entry.

### `:data` API additions

- **Factory**: a public `createCashbackStore(openDriver: () -> SqlDriver, dispatcher: CoroutineDispatcher)` in commonMain, documented as being for tests and custom hosts, so that the `:shared` tests can build in-memory stores.
- **`StoredRule`** (public): `id`, `bank`, `month`, `categoryId?`, `displayName`, `recognizedName?`, `percent`, `upTo`, `baseRate` and `source`. The existing `:data` test DTO of the same name is renamed to `StoredRuleSnapshot` (Task 3).
- **Reads**:
  - `suspend fun rule(id): StoreResult<StoredRule>`;
  - `fun bank(id): Flow<Bank?>`;
  - `fun bankRules(bankId, month): Flow<List<StoredRule>>`, base rate first, then by title in Russian order;
  - `suspend fun ruleAt(bankName, month, category: CategoryChoice): StoredRule?`, which finds the rule that occupies a destination;
  - `fun monthsWithRulesFlow(currentMonth, bankId: BankId? = null): Flow<Set<YearMonth>>`.
- **Unparseable stored percents**: every read skips a rule whose stored percent `Percent.parse` rejects. This is the same rule as the overview fix.
- **Rule edit**: `suspend fun replaceRule(original: RuleId, bankName, month, currentMonth, category: CategoryChoice, percent, upTo): StoreResult<RuleId>`. In one transaction it:
   1. checks the month and the name;
   2. returns `RuleNotFound` if the original is gone;
   3. deletes the original;
   4. deletes whatever occupies the destination `(bank, month, identity)`;
   5. inserts the rule with source `MANUAL`;
   6. bumps recency.

  The edited rule keeps the original's recognised name only when the category identity is unchanged. Any failure rolls back, so both rules stay unchanged.
- **Category search and resolution**, in the public object `CategoryCatalog` in `:data`:
  - `search(query)` returns the dictionary categories whose folded display name or alias contains the folded query, base rate first, then in Russian order;
  - `resolve(text): CategoryResolution` returns `Known(category, match)`, `New(displayName, key)` or `Empty`, using exactly the `collapseWhitespace` + `CategoryNormalizer.normalize` path;
  - `CategoryChoice.FreeText` saving calls `resolve`, so the picker and the store cannot disagree.
- **Public folding**: `foldSearch` becomes public as `searchFold`, for the bank suggestions.
- **Import contract**: `saveImport(bankName, month, currentMonth, entries: List<ConfirmedEntry>)`, where `ConfirmedEntry(category: CategoryChoice, recognizedName: String?, percent, upTo)`:
  - the identity and the display name come from `category` (`Known` → id; `FreeText` → resolved, with the key taken from the edited text);
  - `recognizedName` is provenance only;
  - rows are stored with source `IMPORT`;
  - an unknown id or blank text gives `InvalidEntry(index)`;
  - collapsing and the replace-the-month semantics are unchanged.
- **Mapping helper**: `ImportedEntry.toConfirmedEntry()` (`Known(categoryId)` or `FreeText(displayName)`, plus `recognizedName`) lives in `:shared`'s confirmation logic.

### Drafts across a month change

The editor and confirmation holders observe `session.currentMonth`.

- **Selected month still writable** (it equals the new current month or the one after it): it is kept.
- **Selected month expired**:
  - the selection is cleared and `monthExpired = true`;
  - the input is kept;
  - saving is disabled until the user picks current or next explicitly;
  - the default is not re-applied.
- **Edited rule deleted by cleanup**: the editor re-checks the rule it edits through `rule(id)` only after cleanup for the new month has completed, that is when `session.cleanedMonth` equals the new `currentMonth`. A month change alone never triggers the re-check, so it cannot run before `deletePastMonths` and wrongly find the rule still present. When the re-check (or `RuleNotFound` on save) finds the rule gone, the editor sets `originalGone = true` and offers "save as new". That action switches the editor to new-rule mode and keeps the input. The offer appears without any save attempt.

### Formatting and resources

- `formatPercent(percent, upTo)` gives "5%", "до 7%" and "1,5%". The "до" prefix and the "%" pattern come from resources, and the function takes them as parameters, so it can be tested without resources.
- `formatMonth(month, names)` gives "Декабрь 2026" from the 12 nominative month names in resources.
- All app-authored text is in `shared/src/commonMain/composeResources/values/strings.xml` (Russian only, default locale).
- **Exception to the Russian-only rule**: the launcher name "My Cashback" (Android `app_name` in `androidApp/src/main/res/values/strings.xml`, iOS `CFBundleDisplayName` in `Info.plist`) is the brand name and stays as is. Do not rename or translate it.
- Android packages Compose resources only because `:shared` enables Android resources in its KMP library target (`androidResources { enable = true }`). Without this the APK has no `strings.xml` and every `stringResource` call fails at run time.
- A Gradle task `:shared:verifyNoHardcodedText` fails the build if:
  - any `.kt` file under `shared/src/*Main` contains a Cyrillic character, or
  - such a file contains a string literal passed directly to `Text(` or `contentDescription =`.

  `allTests` and `check` depend on it.

### Accessibility and look

- Each overview line merges its semantics into one description from a resource template, for example "Такси, Альфа, 5%". A line with "up to" uses "до 5%".
- Touch targets use Material 3 defaults or `minimumInteractiveComponentSize()`.
- The theme follows `isSystemInDarkTheme()`.
- Android: `enableEdgeToEdge()`, `windowSoftInputMode="adjustResize"`, and a DayNight-capable window theme.
- Screens use `Scaffold` with safe-drawing and IME insets.
- Lists use `LazyColumn` with stable keys: the rule id, the bank id and the group key.

### UI test platform

- The Compose UI tests live in `shared/src/iosTest` and run with `iosSimulatorArm64Test`, which is part of `allTests`. They drive the real `App(container)` with an in-memory store and a fake clock.
- The Android host does not run Compose UI tests, because that would need Robolectric and `androidx.test` in `:shared`.
- Android is covered by the scripted emulator check in the verification task.

## Development Approach

- **Testing approach**: Regular (code first, then tests).
- Complete each task fully before moving to the next.
- Set `JAVA_HOME` to the Android Studio JBR. Run `./gradlew allTests` after each task.
- Keep state-holder logic free of Compose. Composables only render state and forward intents.
- Code, identifiers, comments and docs in English. Russian only in `strings.xml`, dictionary data and test data. The launcher name "My Cashback" is the one stated exception.
- **CRITICAL: every task MUST include new/updated tests**
- **CRITICAL: all tests must pass before starting next task**

## Implementation Steps

### Task 1: Overview skips unparseable stored percents

**Files:**
- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/Overview.kt`
- Modify: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/OverviewTest.kt`

- [x] change `OverviewRow.toRule()` to skip a row whose stored percent `Percent.parse` rejects, instead of throwing. Keep accepting parseable non-canonical values such as "1.50" and "1,5", which `parse` normalises.
- [x] test an invalid stored value ("abc", "0", "150"): the rule is skipped and the rest of the overview is still emitted, its bank included. Write the value directly through the test helper.
- [x] test that "1.50" and "1,5" are read as `1.5` and compare correctly for best-offer marking
- [x] run `./gradlew allTests` - must pass before task 2

### Task 2: Shared category search and resolution in `:data`

**Files:**
- Create: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CategoryCatalog.kt`
- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/NewRule.kt`, `Overview.kt`
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/CategoryCatalogTest.kt`

- [x] add `CategoryCatalog.search(query)`. It matches the folded query against the display name and the aliases, puts the base rate first and then sorts in Russian order. A blank query returns all categories.
- [x] add `CategoryCatalog.resolve(text)`, which returns `CategoryResolution.Known(category, match)`, `New(displayName, key)` or `Empty`
- [x] make `CategoryChoice.FreeText` saving use `resolve`, so the picker and the store share one path
- [x] make `foldSearch` public as `searchFold`, and update its callers
- [x] write tests:
  - search by display name, by alias and by `ё`/case-folded query;
  - the base rate comes first;
  - resolve: exact, tolerant (a misspelled name), unknown (with its key from the text) and empty;
  - a manual rule saved from free text gets the same identity as `resolve` gives
- [x] run `./gradlew allTests` - must pass before task 3

### Task 3: Read operations for the screens

**Files:**
- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`, `StoreTypes.kt`
- Modify: `data/src/commonMain/sqldelight/ws/karmanov/mycashback/data/db/CashbackRule.sq`, `Bank.sq` (add queries only; no schema change)
- Modify: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/TestStore.kt`, `SaveImportTest.kt`, `ManualRuleTest.kt` (test DTO rename)
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/StoreReadsTest.kt`

- [x] rename the existing test DTO `StoredRule` in `TestStore.kt` to `StoredRuleSnapshot`, so it no longer clashes with the new public type. Keep its fields as they are: `id`, the raw `identity` string, `categoryId`, `displayName`, `recognizedName`, the raw stored `percent` string, `upTo`, `baseRate` and `source`. Update the `rules(bank, month)` helper to return it, and update every construction and assertion in `SaveImportTest` and `ManualRuleTest`. The existing tests must pass unchanged in meaning.
- [x] add the public `StoredRule` and the reads `rule(id)`, `bank(id)` (flow), `bankRules(bankId, month)` (flow) and `ruleAt(bankName, month, category)`. Every read skips rules with an unparseable stored percent.
- [x] add `monthsWithRulesFlow(currentMonth, bankId?)`. It re-emits after writes, deletes and cleanup.
- [x] add the public factory `createCashbackStore(openDriver, dispatcher)` in commonMain, with KDoc saying it is for tests and custom hosts
- [x] write tests for every read:
  - flow re-emission after a save, a delete, a rename, a bank delete and `deletePastMonths`;
  - `bankRules` ordering;
  - `ruleAt` for a known category, for free text that resolves to a known category, and for an unknown name;
  - `monthsWithRulesFlow` for all banks and for one bank;
  - `rule` of a missing id gives `RuleNotFound`
- [x] confirm `verifySqlDelightMigration` still passes (no schema change)
- [x] run `./gradlew allTests` - must pass before task 4

### Task 4: Atomic rule edit

**Files:**
- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/ReplaceRuleTest.kt`

- [x] add `replaceRule(original, bankName, month, currentMonth, category, percent, upTo)`, as described in the architecture decisions:
  - one transaction;
  - the destination occupant is replaced;
  - the result is a `MANUAL` rule;
  - the recognised name is kept only when the identity is unchanged;
  - recency is bumped
- [x] write tests:
  - edits that change the percent only, the bank (an existing bank and a new bank), the month (current ↔ next) and the category;
  - the destination occupied by another rule: the occupant is replaced in the same transaction;
  - the original is missing: `RuleNotFound` and nothing changes;
  - the month is not writable, or the bank name is empty: nothing changes;
  - an unknown category id: both rules are unchanged and no bank is created
- [x] run `./gradlew allTests` - must pass before task 5

### Task 5: Import persistence contract separates provenance from identity

**Files:**
- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`, `NewRule.kt`, `StoreTypes.kt`
- Modify: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/SaveImportTest.kt`, `TestStore.kt`

- [x] add `ConfirmedEntry(category: CategoryChoice, recognizedName: String?, percent, upTo)`, and change `saveImport` to take `List<ConfirmedEntry>`:
  - the identity and the display name come from `category` through `CategoryCatalog.resolve`;
  - `recognizedName` is stored as given;
  - the source is `IMPORT`
- [x] keep `InvalidEntry(index)` for an unknown id or text that resolves to `Empty`. Keep the collapse rule and the replace-the-month semantics.
- [x] remove `ImportedEntry.toNewRule()`, and update the existing tests to the new contract
- [x] write tests:
  - an unknown category whose text was edited gets its key from the edited text, not from the OCR text, while the recognised name is preserved;
  - a hand-added row (`recognizedName = null`);
  - free text that resolves to a known category gets that category's identity;
  - an invalid entry rolls back the whole import
- [x] run `./gradlew allTests` - must pass before task 6

### Task 6: `:shared` build setup, the clock and test infrastructure

**Files:**
- Modify: `gradle/libs.versions.toml`, `shared/build.gradle.kts`, `core/build.gradle.kts`
- Create: `buildSrc/build.gradle.kts`, `buildSrc/src/main/kotlin/GenerateTestFixtures.kt` (moved out of `core/build.gradle.kts`, with a package-name parameter)
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/app/AppClock.kt`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/testing/{TestStore.kt,FakeClock.kt,RealFixtures.kt}`, `shared/src/androidHostTest/.../testing/TestDrivers.android.kt`, `shared/src/iosTest/.../testing/TestDrivers.ios.kt`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/testing/TestInfrastructureTest.kt`
- Delete: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/AppTitleTest.kt`

- [x] add to the catalog and to `:shared`, each with a comment stating its reason:
  - material3 and components-resources;
  - lifecycle-viewmodel-compose and lifecycle-runtime-compose;
  - navigation-compose;
  - the `kotlinSerialization` plugin;
  - ui-test (iosTest);
  - serialization-json (commonTest);
  - sqlite-driver (androidHostTest, with `withHostTest`) and native-driver (iosTest)
- [x] enable Android resources in the `:shared` Android target: `androidResources { enable = true }` inside `kotlin { android { ... } }`, with a comment that Compose resources are not packaged into the Android library otherwise
- [x] configure Compose resources so that `Res` is generated in `ws.karmanov.mycashback.ui.resources` and is internal
- [x] move `GenerateTestFixtures` to `buildSrc` and keep the `:core` generated output identical. Register it in `:shared` for `core/fixtures/real/*.json`, in package `ws.karmanov.mycashback.ui.testing`.
- [x] add `AppClock` (`fun interface AppClock { fun today(): LocalDate }`) and `SystemAppClock`, before any test helper refers to them
- [x] add the test helpers:
  - `testStore()` (an in-memory driver through `createCashbackStore`, with the store dispatcher on the test scheduler);
  - `FakeClock`, which implements `AppClock` with a mutable date;
  - `realPages(shot, engine)`, which parses the embedded JSON into `OcrPage` with a minimal copy of the fixture input model
- [x] write a smoke test:
  - `realPages("rows-dark", "vision")` gives entries through `CashbackImport.entries`;
  - the test store saves and reads a manual rule;
  - `FakeClock` returns the date it was set to after a change;
  - `SystemAppClock.today()` equals `Clock.System.todayIn(TimeZone.currentSystemDefault())`
- [x] run `./gradlew allTests` and `./gradlew :androidApp:assembleDebug` - must pass before task 7 (the `:core` fixture tests must be unchanged)

### Task 7: Session, screenshot-source contracts, container, formatting and messages

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/{ScreenshotSource.kt,PendingImports.kt}`
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/app/{AppSession.kt,AppContainer.kt}`
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/common/{Formatting.kt,UiMessage.kt}`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/{AppSessionTest.kt,FormattingTest.kt,UiMessageTest.kt}`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/importing/PendingImportsTest.kt`

- [x] add `ScreenshotSource`, `ScreenshotResult` and `ScreenshotFailure`, as described in the architecture decisions (contracts only; the launcher and the confirmation come in Task 11)
- [x] add `PendingImports`: an in-memory map from an import id to `List<ImportedEntry>`, with put, read and remove
- [x] add `AppSession`, which runs `onForeground()` as described in the architecture decisions: it publishes `today` and `currentMonth` first, then runs `deletePastMonths`, and sets `cleanedMonth` only after cleanup succeeds
- [x] add `AppContainer` (the store, the clock, the session, the optional `ScreenshotSource`, `PendingImports` and the requested overview month). It is created only after the types it references exist.
- [x] add `formatPercent` and `formatMonth`, which take their resource-derived parts as parameters
- [x] add the sealed `UiMessage` and the exhaustive `StoreError.toUiMessage()`
- [x] write tests:
  - cleanup on start, and again on resume after the fake clock crosses a month boundary (Nov 30 → Dec 1) and a year boundary (Dec 31, 2026 → Jan 1, 2027), checking that the rules of the past month are deleted and `currentMonth` is refreshed;
  - ordering: with the store dispatcher held, `currentMonth` is already the new month while `cleanedMonth` is still the old one; after the deletion runs, `cleanedMonth` equals the new month;
  - a failed cleanup emits `StorageFailure` and leaves `cleanedMonth` unchanged;
  - repeated `onForeground` on the same day changes nothing;
  - `PendingImports` put, read and remove, with distinct ids per import;
  - percent formatting: "5", "до 7", "1,5", "1,125", "100";
  - month formatting for all 12 months and the year;
  - every `StoreError` subtype maps to a `UiMessage`
- [x] run `./gradlew allTests` - must pass before task 8

### Task 8: Overview state holder

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/overview/OverviewHolder.kt`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/overview/OverviewHolderTest.kt`

- [x] state:
  - the shown month;
  - whether the next month is available (from `monthsWithRulesFlow`);
  - the query;
  - the groups;
  - the banks without rules;
  - `isEmpty`, when there are no banks at all;
  - `noResults`, when there is a non-blank query and no groups;
  - a message
- [x] intents: `onQueryChange` (debounced 300 ms, then `overview(month, query)` with `flatMapLatest`), `clearQuery`, `selectMonth(current|next)`, `showMonth(month)` for the post-import request, and `onAddClicked`, which decides between the chooser and the manual editor depending on whether a source is present
- [x] fall back to the current month when the next month loses its rules while shown, or when the session's current month moves past the shown month
- [x] write tests:
  - month switching, and the switch is hidden when the next month has no rules;
  - fallback after deleting the next month's last rule, and after a month change;
  - search debounce with virtual time (intermediate queries do not reach the store), clear, and no results;
  - the hint lists the banks without rules;
  - the empty state;
  - the add decision with and without a source;
  - a flow failure becomes a message, not a crash
- [x] run `./gradlew allTests` - must pass before task 9

### Task 9: Shared editor fields: bank, month, category picker and percent

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/editor/{BankField.kt,MonthField.kt,CategoryPicker.kt,PercentField.kt}`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/editor/EditorFieldsTest.kt`

- [x] `BankField` offers suggestions from `store.banks()` (most recently used first), filtered by `searchFold` substring as the user types. A new name is allowed.
- [x] `MonthField` offers the choices current and next, and has a `pickedByHand` flag:
  - the default comes from `importMonthChoice(today, bankHasRules(bank, current))` and is re-evaluated when the bank changes, unless the user picked a month by hand;
  - an expired selection sets `monthExpired` and clears the selection, as described in the architecture decisions
- [x] `CategoryPicker` shows `CategoryCatalog.search(text)` with the base rate first. Typed text is resolved through `CategoryCatalog.resolve`:
  - a known result (exact or tolerant) is shown as that category;
  - "new category" is offered only for `New`;
  - `Empty` offers nothing
- [x] `PercentField` parses through `Percent.parse` after trimming, accepts a comma or a dot, and shows an inline error for an empty, malformed or out-of-range value
- [x] write tests:
  - suggestions, their order and filtering;
  - the month default on the 21st and the 22nd of a 31-day month, with and without current-month rules;
  - re-evaluation when the bank changes, and no re-evaluation after a manual pick;
  - picker search by alias, and a tolerant match shown as the dictionary category without the "new" option;
  - an unknown name offered as new;
  - percent validation ("0", "100", "100,5", "1,5", "abc", "")
- [x] run `./gradlew allTests` - must pass before task 10

### Task 10: Manual rule editor holder

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/editor/RuleEditorHolder.kt`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/editor/RuleEditorHolderTest.kt`

- [x] modes:
  - new rule, optionally prefilled with a bank and a month (a prefilled month counts as picked by hand);
  - edit, which preloads from `rule(id)`; `importMonthChoice` is not applied
- [x] replacement notice: when `ruleAt(bank, month, category)` finds a rule other than the original, show it before saving
- [x] save: `saveManualRule` for a new rule, `replaceRule` for an edit. Map errors to messages. Emit `Saved` on success.
- [x] leave handling: track `dirty` (any input differs from the initial or preloaded values), and add `requestLeave()`, `confirmLeave()` and `cancelLeave()` as described in the navigation decisions; `Leave` is emitted only when unchanged or after approval
- [x] drafts across a month change, as described in the architecture decisions:
  - an expired month must be picked explicitly;
  - the edited rule is re-checked through `rule(id)` only once `session.cleanedMonth` equals the new `currentMonth`, never on the month change alone;
  - a rule found gone sets `originalGone`, and "save as new" switches to new mode with the input kept
- [x] write tests:
  - preload of every field;
  - an edit that changes the bank, the month or the category;
  - the replacement notice for a new rule and for an edit;
  - validation that blocks saving;
  - a store error shown as a message;
  - leaving: `requestLeave()` without changes emits `Leave` at once; with changes it sets `confirmLeave` and emits nothing until `confirmLeave()`; `cancelLeave()` keeps the input;
  - across a year boundary (Dec 31, 2026 → Jan 1, 2027), with selected Dec 2026 (expired, input kept, save blocked until a pick) and with selected Jan 2027 (kept);
  - an edit of a Dec 2026 rule deleted by cleanup, followed by "save as new";
  - the race, across the same year boundary: the editor holds an edit of a Dec 2026 rule; the clock moves to Jan 1, 2027 and `onForeground()` runs with the store dispatcher held, so `currentMonth` is published and the re-check is pending while the deletion has not run yet. Assert that the month is marked expired, `originalGone` is still false, and no "rule still exists" result is recorded. Release the dispatcher so the deletion runs. Assert that `originalGone` becomes true and "save as new" is offered, with no save attempted (no `replaceRule` or `saveManualRule` call: the store holds no new rule and no `RuleNotFound` from a save is involved)
- [x] run `./gradlew allTests` - must pass before task 11

### Task 11: Import launcher and confirmation holder

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/importing/{ImportLauncher.kt,ImportConfirmationHolder.kt}`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/importing/{ImportConfirmationHolderTest.kt,ImportEndToEndTest.kt,FakeScreenshotSource.kt}`

- [x] add `ImportLauncher`: pick, then `CashbackImport.entries`, then one of "nothing recognised", the confirmation (entries stored in `PendingImports`) or a message. It also collects `deliveredPages`.
- [x] confirmation rows:
  - a stable row id;
  - the original OCR text (`recognizedName`, kept separately);
  - the editable category selection;
  - the percent and "up to";
  - `checked = selected`;
  - a marker: tolerant ("check"), new or none
- [x] intents:
  - toggle a row;
  - edit a row through the same picker and percent field;
  - remove a row;
  - add a row by hand (with no recognised name);
  - change the bank and the month (the same fields as the editor)
- [x] warn when `bankHasRules(bank, month)`. Disable saving when no row is checked, the bank name is empty or no month is selected.
- [x] on save, call `saveImport` with only the checked rows as `ConfirmedEntry`. The success result carries the month for the overview request.
- [x] track `dirty` and add `requestLeave()`, `confirmLeave()` and `cancelLeave()`, the same leave action used by every back path. Apply the drafts-across-a-month-change rule.
- [x] write tests:
  - the initial checks come from `selected`;
  - edit, remove and add;
  - the replace warning;
  - save passes only the checked rows, the edited unknown category gets its key from the edited text, and the recognised name is preserved for imported rows and absent for added ones;
  - leaving with and without changes: `requestLeave()` on an unchanged confirmation emits `Leave`; on a dirty one it asks, and nothing is saved after `confirmLeave()`;
  - the empty import gives "nothing recognised";
  - an expired month across a year boundary;
  - the launcher with a fake source for pages, cancelled and failed
- [x] write an end-to-end test on the real fixtures (`rows-selectable` and `tiles-2col`, Vision and Paddle): pages → `CashbackImport.entries` → holder → save → the overview for that month contains exactly the checked categories for the bank
- [x] run `./gradlew allTests` - must pass before task 12

### Task 12: Bank screen and banks list holders

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/banks/{BanksHolder.kt,BankDetailHolder.kt}`
- Create: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/banks/{BanksHolderTest.kt,BankDetailHolderTest.kt}`

- [x] `BanksHolder` lists `store.banks()`, most recently used first
- [x] `BankDetailHolder` uses `bank(id)` and `bankRules(id, month)`:
  - the month switch is available when this bank has rules next month, with the same fallback rule as the overview;
  - delete a rule;
  - rename the bank, where `BankNameTaken` gives a message naming the other bank;
  - delete the bank after confirmation, which emits `Closed`;
  - the bank disappearing also closes the screen
- [x] write tests:
  - the list order;
  - rules for the month and month switching or fallback;
  - rename success, a taken name and an empty name;
  - rule delete;
  - bank delete with confirmation
- [x] run `./gradlew allTests` - must pass before task 13

### Task 13: App shell: theme, resources, navigation and platform wiring

**Files:**
- Create: `shared/src/commonMain/composeResources/values/strings.xml`
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/app/{Theme.kt,AppNavigation.kt,HolderViewModel.kt,Messages.kt,LeaveGuard.kt}`
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/App.kt`, `shared/src/iosMain/.../MainViewController.kt`, `shared/build.gradle.kts` (`verifyNoHardcodedText`)
- Modify: `androidApp/.../MyCashbackApplication.kt`, `MainActivity.kt`, `androidApp/src/main/AndroidManifest.xml`
- Modify: `iosApp/iosApp/ContentView.swift` (only if the inset handling needs it)
- Modify: `shared/src/iosTest/.../StoreWiringTest.kt`
- Create: `shared/src/iosTest/kotlin/ws/karmanov/mycashback/ui/AppShellUiTest.kt`

- [x] build the Material 3 light and dark theme following the system
- [x] build `HolderViewModel`, the typed routes and the `NavHost`, with back arrows on non-root screens and the iOS back gesture if it is supported
- [x] build `LeaveGuard`, one composable helper for screens with a leave-guarded holder: it gives the top-bar back arrow an `onClick` that calls `holder.requestLeave()`, installs a `BackHandler` that calls the same action (Android system back and gesture, iOS edge-swipe), shows the discard dialog while `confirmLeave` is set, and pops the back stack only on `Leave`. The back arrow never pops directly on these screens.
- [x] connect `LifecycleStartEffect` → `session.onForeground()`, root collection of `deliveredPages`, and `messageText(UiMessage)`
- [x] replace the placeholder (`APP_TITLE`, `warmUpStore`) with `App(container)`:
  - Android: the container lives in `MyCashbackApplication`; the Activity uses `enableEdgeToEdge()`, `adjustResize` and a DayNight window theme;
  - iOS: `MainViewController()` builds the container with `SystemAppClock` and no screenshot source
- [x] keep the launcher name "My Cashback" (`app_name`, `CFBundleDisplayName`) unchanged: it is the brand name and the stated exception to the Russian-only rule
- [x] add `verifyNoHardcodedText` and wire it into `check` and `allTests`
- [x] update `StoreWiringTest` to build the container through the real iOS factory (lazy opening is still proven)
- [x] write `AppShellUiTest` (iOS simulator):
  - the app starts on the overview, and a string from `strings.xml` is displayed (resources load);
  - navigating to the banks list and back with the on-screen back button;
  - the foreground hook runs cleanup with the fake clock
- [x] run `./gradlew allTests` and `./gradlew :androidApp:assembleDebug` - must pass before task 14

### Task 14: Screens

**Files:**
- Create: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/overview/OverviewScreen.kt`, `ui/banks/{BanksScreen.kt,BankDetailScreen.kt}`, `ui/editor/{RuleEditorScreen.kt,CategoryPickerSheet.kt}`, `ui/importing/ImportConfirmationScreen.kt`
- Modify: `shared/src/commonMain/composeResources/values/strings.xml`
- Create: `shared/src/iosTest/kotlin/ws/karmanov/mycashback/ui/MainPathsUiTest.kt`

- [x] overview:
  - the title "Декабрь 2026";
  - the two-segment month switch;
  - the search field with debounce and a clear button, and "Ничего не найдено";
  - groups with the base rate first, lines by percent, the best offers emphasised, and a one-bank group on one row;
  - the hint "Нет категорий на этот месяц: …" with a tappable bank that opens the add flow prefilled with that bank and month;
  - the empty state with a primary action;
  - "Добавить" (the chooser when a source exists);
  - an entry to the banks list;
  - a tapped line opens the bank screen
- [x] banks list and bank screen: the rule list with edit and delete, add a rule (prefilled bank and month), a rename dialog with an inline error, and a delete-bank confirmation
- [x] rule editor:
  - the bank field with suggestions;
  - the month segments, with the expired-month notice;
  - the category picker sheet (search, base rate first, resolved typed text, "new category");
  - the percent field with an inline error;
  - the "up to" switch;
  - the replacement notice;
  - the "rule was deleted" notice with "save as new";
  - the top-bar back arrow and system back through `LeaveGuard`
- [x] import confirmation:
  - the bank and month fields;
  - checkbox rows with the recognised name when it differs, and the tolerant and new markers;
  - row edit, remove and add;
  - the replace warning;
  - saving disabled by the rules in Task 11;
  - the leave confirmation through `LeaveGuard`, for the top-bar back arrow, system back and the iOS edge-swipe alike;
  - "nothing recognised" with "enter by hand"
- [x] accessibility: every icon button has a Russian content description; each overview line merges bank, category and percent; touch targets are at least 48 dp
- [x] lists: `LazyColumn` with stable keys; `Scaffold` with safe-drawing and IME insets
- [x] write `MainPathsUiTest` (iOS simulator, `runComposeUiTest`, in-memory store, fake clock):
  - empty state → add a rule by hand (bank, category from the picker, percent) → it appears in the overview;
  - search filters the list, and "Ничего не найдено" appears;
  - delete a rule from the bank screen → it disappears from the overview;
  - the confirmation screen with a fake source and a real fixture saves the checked rows;
  - a dirty confirmation: uncheck a row, tap the actual top-bar back arrow (found by its content description) → the discard dialog appears and the screen stays; cancel keeps the edit; tap the arrow again and confirm → the app returns to the overview and nothing was saved for the bank;
  - an unchanged confirmation: tap the back arrow → it pops at once without a dialog
- [x] run `./gradlew allTests` (`verifyNoHardcodedText` included) - must pass before task 15

### Task 15: Verify acceptance criteria

- [x] run `./gradlew allTests`, `./gradlew :androidApp:assembleDebug`, and an `xcodebuild` simulator build of `iosApp` with derived data outside the repository
  - Result: all three pass. Tests: `:core` 299 (JVM) and 299 (iOS simulator); `:data` 168 (Android host) and 163 (iOS simulator); `:shared` 123 (Android host) and 133 (iOS simulator, the Compose UI tests included). No failures, no skips. `xcodebuild -scheme iosApp -destination "platform=iOS Simulator,name=iPhone 17" -derivedDataPath /tmp/mycashback-s4.noindex/dd build` gives BUILD SUCCEEDED.
- [x] run `./gradlew :shared:verifyNoHardcodedText`. Grep `shared/src/*Main` for Cyrillic, and confirm that the only Russian text outside `strings.xml` is dictionary data and test data. Confirm the launcher name is still "My Cashback" on both platforms (the stated brand-name exception).
  - Result: `verifyNoHardcodedText` passes. In `shared/src/*Main` only `composeResources/values/strings.xml` contains Cyrillic; `androidApp` and `iosApp` sources contain none. Outside `:shared`, Cyrillic is only in `:core` and `:data`: dictionary data, parser keywords and examples in KDoc comments. `app_name` and `CFBundleDisplayName` are still "My Cashback".
  - Found and fixed during the emulator check: the category picker sheet used Material's default drag handle, whose accessibility description comes from the library in the device language ("Drag handle" on an English device). The sheet now uses a drag handle that looks the same, described by the new `picker_drag_handle` resource ("Маркер перемещения"). `MainPathsUiTest.addARuleByHandFromTheEmptyState` checks that the Russian description is present and "Drag handle" is not.
- [x] check that `:core` and `:data` have no Compose dependency (`./gradlew :core:dependencies :data:dependencies`, all configurations), and that `ui/` holders and screens import no `app.cash.sqldelight` or `core.parser` internals
  - Result: no Compose artifact in any `:core` or `:data` configuration. Holders and screens under `ui/` import nothing from `app.cash.sqldelight`. From `:core` they import only public value types and entry points: `core.parser.Percent` and `core.parser.OcrPage` (both public API listed in Context), `core.category.{Category, CategoryDictionary, MatchKind}`, `core.importing.{CashbackImport, ImportedEntry}` and `core.month.importMonthChoice`. They import no parser internals.
- [x] check the dependency graphs, as in stage 3: the `:shared` and `:data` Android runtime and iOS klib configurations, plus `:androidApp` `releaseRuntimeClasspath`:
  - check them against the allowlist, extended with `org.jetbrains.androidx.lifecycle`, `navigation`, `savedstate`, `navigationevent`, `org.jetbrains.compose.*` and `kotlinx-serialization`;
  - confirm that no okhttp, ktor, retrofit, volley, cronet, grpc, firebase, crashlytics, play-services, analytics, sentry, bugsnag or appcenter artifact is present;
  - report any artifact that is not on the allowlist
  - Result: 306 unique artifacts across the 7 graphs (`:shared` and `:data` `androidRuntimeClasspath`, `iosArm64CompileKlibraries` and `iosSimulatorArm64CompileKlibraries`, plus `:androidApp` `releaseRuntimeClasspath`), and no denylist match. Off the allowlist, each is transitive with no networking or analytics, and stage 3 already accepted every one: `org.jetbrains.kotlinx:atomicfu*` (kotlinx-coroutines), `org.jetbrains.skiko:skiko*` (Compose UI), `com.google.guava:listenablefuture` (`androidx.core`), `org.jspecify:jspecify` (`androidx.collection`) and `org.jetbrains:annotations` (kotlin-stdlib).
- [x] check that the merged manifest and `aapt dump permissions` of the debug APK list no `android.permission.INTERNET`
  - Result: no `android.permission.INTERNET`. The APK declares and uses only `ws.karmanov.mycashback.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (androidx.core).
- [x] check that the debug APK contains the Compose resources: `unzip -l` lists the `composeResources/.../values/strings.commonMain.cvr` (or the generated equivalent) entry from `:shared`
  - Result: the APK has `assets/composeResources/ws.karmanov.mycashback.ui.resources/values/strings.commonMain.cvr` and the seven `drawable/ic_*.xml` icons.
- [x] iOS simulator:
   1. install and launch the app with `xcrun simctl`;
   2. take a screenshot of the empty overview with `xcrun simctl io <udid> screenshot` into `/tmp/mycashback-s4/`;
   3. confirm that `MainPathsUiTest` (empty state → add by hand → appears) passed on the simulator as part of `allTests`
  - Result: the app installed and launched on the iPhone 17 simulator (iOS 27.1). `/tmp/mycashback-s4/ios-empty-overview.png` shows "Декабрь 2026", the empty-state text, "Добавить" and the banks icon. `MainPathsUiTest` ran 6 tests on `iosSimulatorArm64Test` with 0 failures, including `addARuleByHandFromTheEmptyState`.
- [x] Android emulator (boot an existing AVD with `emulator -avd <name> -no-window` if none is running):
   1. `installDebug`, then launch with `am start`;
   2. use `uiautomator dump` and confirm that the empty-state explanation and the "Добавить" label from `strings.xml` are present as text. This proves a string resource actually loads on Android; a missing resource fails here, not only at the next tap;
   3. find the empty-state action and the fields by text or content description, and drive "add a rule by hand" with `adb shell input` (ASCII bank name, category picked from the list, percent "5");
   4. confirm the rule appears in the overview;
   5. rotate and toggle dark mode while the editor holds input (`settings put system user_rotation`, `cmd uimode night yes`), and confirm the input survives;
   6. save screenshots to `/tmp/mycashback-s4/`
  - Result (AVD `Medium_Phone_API_36.1`, headless): after `installDebug` and `pm clear`, `am start` opened the overview. `uiautomator dump` lists "Пока нет ни одной категории кешбэка", "Добавьте категории, которые банки дали на этот месяц." and "Добавить" as text. The rule was added by tapping "Добавить" and entering the bank "Alfa" with `input text`. "Авиабилеты" was then picked from the picker list and the percent set to 5. Rotating to landscape (`user_rotation 1`), then `cmd uimode night yes`, then rotating back kept all of the input: bank, month, category and "5". After "Сохранить" the overview shows one line described as "Авиабилеты, Alfa, 5%". The screenshots are in `/tmp/mycashback-s4/`: `android-empty-overview.png`, `android-editor-landscape.png`, `android-editor-landscape-dark.png`, `android-editor-dark.png`, `android-overview-after-add-dark.png` and `android-overview-after-add-light.png`.
- [x] the project has no linter or coverage tool. Instead, confirm that every requirement in the ticket's Tests section has a named test, and list them in this task.
  - Result: every requirement has a named test. The holder and logic tests run on both the Android host and the iOS simulator. The Compose UI tests run on the iOS simulator only.
    - Overview holder (`OverviewHolderTest`):
      - month switching: `showsTheCurrentMonthAndSwitchesToTheNextOne`, `theSwitchIsHiddenWhenTheNextMonthHasNoRules`;
      - fallback: `fallsBackToTheCurrentMonthWhenTheNextMonthLosesItsLastRule`, `fallsBackWhenTheCurrentMonthMovesPastTheShownMonth`;
      - search debounce: `searchIsDebouncedSoIntermediateQueriesDoNotReachTheStore`;
      - hint: `theHintListsTheBanksWithoutRulesInTheShownMonth`;
      - empty state: `theEmptyStateIsShownOnlyWithoutAnyBank`.
    - Bank screen: `BankDetailHolderTest` (13 tests: rules per month, rename, delete) and `BanksHolderTest`.
    - Manual editor (`EditorFieldsTest`, `RuleEditorHolderTest`):
      - suggestions: `bankSuggestionsComeMostRecentlyUsedFirst`, `bankSuggestionsAreFilteredByFoldedSubstringAsTheUserTypes`;
      - month default and its re-evaluation: `theMonthDefaultOnThe21stAndThe22ndOfA31DayMonth`, `theDefaultIsReEvaluatedWhenTheBankChanges`, `aManualPickStopsTheReEvaluation`;
      - validation: `percentValidation`, `invalidInputBlocksSaving`;
      - replacement notice: `aNewRuleShowsTheRuleItWouldReplace`, `anEditShowsTheOtherRuleItWouldReplace`.
    - Import confirmation (`ImportConfirmationHolderTest`):
      - initial checks from `selected`: `rowsStartFromTheRecognisedEntries`;
      - edit, remove and add: `rowsAreToggledEditedRemovedAndAdded`;
      - replace warning: `replacingExistingRulesIsWarnedAbout`;
      - only the checked rows are saved: `saveStoresOnlyTheCheckedRows`;
      - leave confirmation: `anUnchangedConfirmationLeavesAtOnce`, `aChangedConfirmationAsksBeforeLeaving`.
    - Past-month cleanup with a fake clock (`AppSessionTest`): `startDeletesRulesOfMonthsBeforeToday`, `cleansOnStartAndAgainAfterAMonthBoundary`, `cleansOnStartAndAgainAfterAYearBoundary`.
    - End-to-end import from the real fixtures (`ImportEndToEndTest`): `rowsSelectableVision`, `rowsSelectablePaddle`, `tiles2colVision`, `tiles2colPaddle`. Each runs pages → `CashbackImport.entries` → confirmation → `saveImport` → overview; the UI-level check is `MainPathsUiTest.theConfirmationSavesTheCheckedRowsOfARealScreenshot`.
    - Compose UI main paths on the iOS simulator, inside `allTests` (`MainPathsUiTest`): `addARuleByHandFromTheEmptyState`, `searchFiltersTheListAndSaysWhenNothingMatches`, `aRuleDeletedOnTheBankScreenLeavesTheOverview`. The shell is covered by `AppShellUiTest`.
    - Formatting (`FormattingTest`): `formatsPercents`, `percentPatternComesFromTheCaller`, `formatsEveryMonthWithItsYear`, `monthNamesMustBeTwelve`.
    - Unparseable stored percents: `OverviewTest.aRuleWithAnUnparseableStoredPercentIsSkipped`, `OverviewTest.parseableNonCanonicalStoredPercentsAreReadAsTheirCanonicalValue`, `StoreReadsTest.ruleWithAnUnparseableStoredPercentIsRuleNotFound`.

### Task 16: Update documentation

- [ ] update `README.md`:
  - describe `:shared` as the real app;
  - add the new dependencies and their reasons, including why `:shared` enables Android resources;
  - explain how to run the tests, including that the Compose UI tests run on the iOS simulator in `allTests` and that `verifyNoHardcodedText` is part of the build;
  - describe what the `:shared` tests cover;
  - state that the launcher name "My Cashback" is the brand name and the one exception to the Russian-only interface rule;
  - remove the placeholder wording
- [ ] create `docs/ui.md`:
  - the screens and their behaviour;
  - the navigation routes and back handling on each platform, including that the back arrow, system back and the iOS edge-swipe share the holder's leave request;
  - the state-holder pattern, `AppSession`, `AppClock`, the foreground cleanup and its `cleanedMonth` completion signal;
  - the drafts-across-a-month-change rules;
  - the string resources and the no-hard-coded-text check;
  - the `ScreenshotSource` contract the next stage must implement, and how to pass it to `App`;
  - how to run the UI tests
- [ ] update `docs/storage.md` with the new reads, `replaceRule`, `CategoryCatalog`, the `ConfirmedEntry` import contract, the skipping of unparseable percents and the public test factory. Cross-link `docs/import.md` to the new contract.
- [ ] the project has no AGENTS.md or CLAUDE.md. Make all changes in the files that hold the content.

## Post-Completion

- Visually review the screens on a real device in light and dark mode and with large font scaling.
- Open a PR from `task/s4-screens` to `master`.
