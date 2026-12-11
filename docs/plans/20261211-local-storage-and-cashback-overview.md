# Local storage and the cashback overview (stage 3)

## Overview

This stage adds a new Kotlin Multiplatform module, `:data`. It stores banks and their monthly cashback rules in SQLite through SQLDelight on Android and iOS, enforces the month rules, and exposes the overview the main screen needs as a `Flow`. It also makes four `:core` changes:

- a total ordering on `Percent`;
- the brightness ratio rule;
- folding of Latin look-alike letters inside Cyrillic words;
- the dictionary gaps from the stage 2 acceptance review.

There is no UI, no view model and no OCR in this stage. The apps create the store at launch and the placeholder screen runs one read through it, which proves that they link against the driver. The database is opened lazily on the store dispatcher, never on the UI thread.

## Context

- `:core` (pure KMP: `jvm`, `iosArm64`, `iosSimulatorArm64`; its only dependency is kotlinx-datetime):
  - `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackEntry.kt`: `Percent`, a value class holding the canonical decimal string. It has no ordering yet.
  - `.../core/parser/CategoryKey.kt`: `categoryKey` (lower-case, `ё`→`е`, non-alphanumerics become spaces, whitespace collapsed).
  - `.../core/parser/SelectionClassifier.kt`: `MIN_GAP = 0.15`, `lowGroupMax`.
  - `.../core/category/CategoryData.kt`, `CategoryDictionary.kt` (`VERSION = 1`), `CategoryNormalizer.kt` (`normalize`, `repairDisplay`).
  - `.../core/importing/ImportedEntry.kt` and `.../core/month/ImportMonth.kt`. `ImportMonth.kt` has `importMonthChoice(today, bankHasCurrentMonthCategories)`, which uses `kotlinx.datetime.YearMonth`.
- Tests that this stage changes:
    - `core/src/commonTest/.../parser/SelectionClassifierTest.kt` (the `0.25` / `0.25 + MIN_GAP` boundary case);
    - `CategoryKeyTest.kt`;
    - `category/CategoryDictionaryTest.kt`;
    - `CategoryNormalizerTest.kt`;
    - `importing/CashbackImportTest.kt`.
- Fixture check for the ratio rule. Every brightness split in the existing fixtures already satisfies "low max ≤ high min / 2":
    - `light-theme-selection`: 0.26 against 0.72;
    - `dimmed-second-page`: 0.25 against 0.79;
    - real dimmed rows: 0.14–0.17 against 0.58–0.75.

    So no fixture expectation should change.

  - `:shared` (`shared/build.gradle.kts`): an Android KMP library plus the static iOS framework `Shared`. It has `api(project(":core"))`, `App()` in `shared/src/commonMain/.../ui/App.kt`, and `MainViewController()` in `shared/src/iosMain/...`.
  - `:androidApp`: `MainActivity` calls `setContent { App() }`. The manifest has no permissions.
  - `iosApp/iosApp.xcodeproj/project.pbxproj`: `OTHER_LDFLAGS` is set in both build configurations.
  - `gradle/libs.versions.toml`: Kotlin 2.5.0, AGP 9.5.3, Compose MP 1.13.0, kotlinx-datetime 0.8.0, compile SDK 37.2, min SDK 26.
  - Build: set `JAVA_HOME` to the Android Studio JBR. `./gradlew allTests` runs every module's tests. The project has no linter and no coverage tool, and this stage adds none.

### New dependencies and the reason for each

- **SQLDelight Gradle plugin**, the latest stable 2.x that supports AGP 9 and the `com.android.kotlin.multiplatform.library` plugin. It generates the schema and queries and verifies migrations.
- **`app.cash.sqldelight:android-driver`** (androidMain) and **`native-driver`** (iosMain): the platform SQLite drivers. Their transitive dependencies are `androidx.sqlite` and touchlab `sqliter` / `stately`. None of them does networking.
- **`app.cash.sqldelight:coroutines-extensions`** (commonMain): exposes queries as `Flow`. It brings in `org.jetbrains.kotlinx:kotlinx-coroutines-core`, which is pinned explicitly.
- **`app.cash.sqldelight:sqlite-driver`** (`androidHostTest` only): the JDBC driver for the common tests on the host. It is used in memory, and with a temporary file for the reopen test. It is never packaged into the APK.
- **`org.jetbrains.kotlinx:kotlinx-coroutines-test`** (commonTest only): `runTest` and test dispatchers for the suspend and `Flow` tests. It comes from the same project as coroutines-core.
- **`org.robolectric:robolectric`** (`androidHostTest` only).
  - **Why:** the Android wiring test must call the real Android factory and open the schema through the real `AndroidSqliteDriver`, including its foreign-key callback. Those need an Android `Context` and Android's SQLite classes on the host, and the JDBC driver cannot provide either.
  - **Scope:** test-only, never packaged into the APK.
  - **No extra libraries:** the application comes from `RuntimeEnvironment.getApplication()`, so `androidx.test` is not added.
  - **SDK level:** if the pinned Robolectric release does not support compile SDK 37, the test uses `@Config(sdk = ...)` with the highest SDK level that release supports.
  - **Build-time download:** Robolectric fetches its `android-all` runtime jar from Maven Central at test time. This is test-build network access only; the app does none.
- **Not added:** Turbine, `androidx.test`, and any JVM target for `:data`. Host tests run on the Android host target.
- If no stable SQLDelight release works with AGP 9 and the KMP Android library plugin, stop and report. Do not downgrade AGP or Kotlin.

## Architecture decisions

### `:core` changes

- **Percent ordering:** `Percent : Comparable<Percent>` compares the canonical strings as exact decimals:

  1. compare the integer parts by length, then lexicographically;
  2. compare the fractions after right-padding them with zeros to the same length.

  `compareTo == 0` exactly when the values are equal, because canonical strings are unique.

- **Ratio rule:** `SelectionClassifier` gets a constant `MAX_LOW_TO_HIGH_RATIO = 0.5`. There are two groups only when the existing conditions hold and `lowMax <= highMin * MAX_LOW_TO_HIGH_RATIO`.
- **Look-alike folding:**
  - One internal table maps the Latin letters a c e o p x y k m t h b to their Cyrillic look-alikes а с е о р х у к м т н в.
  - Upper case maps to upper case and lower case to lower case. Lower-case `b` maps to `в`, so the key stays case-insensitive.
  - A "word" is a maximal run of letters and digits.
  - `categoryKey` folds each word that contains at least one Cyrillic letter.
  - `CategoryNormalizer.repairDisplay` applies the same per-word fold, preserving case, before the case-noise repair. The fold also runs when the name has no case noise.
  - All-Latin words are untouched.
- **Dictionary data** (`VERSION` goes from 1 to 2):
  - "Спорт" → `sport_goods`, "Дети" → `kids`, "Здоровье" → `medicine`, "Транспорт" → `public_transport`;
  - a new `auto` category, "Авто", with the alias "Автомобиль";
  - a new `electronics_appliances` category, "Электроника и бытовая техника";
  - "Красота" is removed from `beauty` and becomes a new `beauty_general` category, "Красота". "Салоны красоты" and "Парикмахерские" stay in `beauty`;
  - "Красота и здоровье" and "Аптеки и оптика" stay unknown.

### The `:data` module

- **Package:** `ws.karmanov.mycashback.data`. The generated database `CashbackDatabase` is in `ws.karmanov.mycashback.data.db`.
- **Targets:** `android` (KMP Android library with `withHostTest {}`), `iosArm64` and `iosSimulatorArm64`.
- **Dependencies:** `api(project(":core"))`. No Compose.
- **SQL dialect:** the SQLDelight default, SQLite 3.18, because that is the SQLite version Android 8 ships. So the schema and queries use no UPSERT, no window functions and no `RENAME COLUMN`.

#### Schema (version 1, in `data/src/commonMain/sqldelight/ws/karmanov/mycashback/data/db/*.sq`)

The `bank` table:

| Column | Definition |
|---|---|
| `id` | `INTEGER PRIMARY KEY AUTOINCREMENT`; ids are never reused |
| `name` | `TEXT NOT NULL`, with a non-empty `CHECK` |
| `match_key` | `TEXT NOT NULL UNIQUE`, with a non-empty `CHECK` |
| `last_used` | `INTEGER NOT NULL DEFAULT 0`: the recency counter value from the bank's last use |

The `cashback_rule` table:

| Column | Definition |
|---|---|
| `id` | `INTEGER PRIMARY KEY AUTOINCREMENT` |
| `bank_id` | `REFERENCES bank(id) ON DELETE CASCADE` |
| `month` | `INTEGER NOT NULL`, encoded as `year * 100 + month` so that it sorts and compares across year boundaries |
| `category_identity` | `TEXT NOT NULL` |
| `category_id` | `TEXT`; null for an unknown category |
| `display_name` | `TEXT NOT NULL` |
| `recognized_name` | `TEXT`; nullable |
| `percent` | `TEXT NOT NULL` |
| `up_to` | Boolean |
| `base_rate` | Boolean |
| `source` | `TEXT` with `CHECK IN ('import','manual')` |

Constraints and indexes on `cashback_rule`:

- `UNIQUE(bank_id, month, category_identity)`;
- an index on `month`;
- `CHECK` constraints on the non-empty text columns.

The `recency_counter` table is a one-row table and part of schema version 1:

| Column | Definition |
|---|---|
| `id` | `INTEGER PRIMARY KEY CHECK (id = 1)` |
| `value` | `INTEGER NOT NULL CHECK (value >= 0)` |

- The `.sq` file seeds its single row, `(1, 0)`, with an `INSERT` statement, so `Schema.create` creates the row.
- The counter is independent of bank rows. Deleting banks, including all of them, never lowers or resets it.

#### Category identity

- A known category is stored as `"id:" + categoryId` and an unknown one as `"key:" + categoryKey`. The prefixes make a collision impossible.
- Both kinds are built by one internal value type, `CategoryIdentity`.

#### Migrations

- `schemaOutputDirectory = src/commonMain/sqldelight/databases`, with the generated `1.db` committed.
- `verifyMigrations = true`.
- `verifySqlDelightMigration` is wired into `check` and into `:data:allTests`, so the acceptance command runs it.

#### Foreign keys and deletes

- Each platform opener turns on foreign-key enforcement.
- Deleting a bank still deletes its rules explicitly in the same transaction, so correctness never depends on the pragma.

#### Entry points and lazy opening

The plan uses deferred opening.

- **Factories:** the public factories are plain functions. They do no I/O, and they only capture what the opener needs.
- **First operation:**
  - The first operation, a suspend call or the first collection of a flow, runs inside `withContext(dispatcher)`, where `dispatcher` is the store dispatcher.
  - On that dispatcher it calls an internal `ensureOpen()`, which is guarded by a `Mutex` and runs once.
  - `ensureOpen()` builds the driver, creates the directory, creates the schema when needed, turns on foreign keys and constructs `CashbackDatabase`.
  - Flows are built as `flow { ensureOpen(); emitAll(query...) }.flowOn(dispatcher)`.
- **Android:**
  - The factory is `createCashbackStore(context: Context): CashbackStore` (androidMain). It only keeps `context.applicationContext`.
  - The opener builds an `AndroidSqliteDriver` for `cashback.db` in the app's private database directory. It uses a callback whose `onOpen`/`onConfigure` turns on foreign keys.
- **iOS:**
  - The factory is `createCashbackStore(directory: String? = null): CashbackStore` (iosMain). It does no file-system work.
  - The opener resolves `null` to `Library/Application Support/MyCashback`, creates the directory if it is missing, and builds a `NativeSqliteDriver` with `extendedConfig.basePath = directory` and `foreignKeyConstraints = true`.
  - A later stage can pass an App Group path without changing the API.
- **Internal constructor:** `CashbackStore(openDriver: () -> SqlDriver, dispatcher: CoroutineDispatcher)`. The public factories pass `Dispatchers.IO`.
- **Apps:** `MainActivity` and `MainViewController` call the factories, which are free of I/O. Neither opens the database synchronously.
- **Tests:**
  - commonTest declares `expect fun inMemoryDriver(): SqlDriver` and `expect fun fileDriver(name: String): SqlDriver`. `fileDriver` opens a file in a temporary directory and is used for the reopen test.
  - `androidHostTest` implements them with JDBC: in memory on a single static connection, or `jdbc:sqlite:<tmp>/<name>`.
  - `iosTest` implements them with `NativeSqliteDriver`: `inMemory = true` with a unique name per call, or a temporary `basePath`.
  - The helper `testStore()` builds the store with a test dispatcher.

#### Public API (all in `CashbackStore`)

- **Types:**
  - `StoreResult<T>`: a sealed class with `Ok(value)` and `Err(error: StoreError)`.
  - `StoreError` (sealed): `MonthNotWritable(target, current)`, `EmptyBankName`, `BankNameTaken(other: Bank)`, `BankNotFound(id)`, `RuleNotFound(id)`, `UnknownCategory(id)`, `EmptyCategoryName`, `InvalidEntry(index)`.
  - Expected failures are always returned. Only unexpected driver failures throw.
- **Writes:**
  - `suspend fun saveImport(bankName, month: YearMonth, currentMonth: YearMonth, entries: List<ImportedEntry>): StoreResult<Bank>`.
  - `suspend fun saveManualRule(bankName, month, currentMonth, category: CategoryChoice, percent: Percent, upTo: Boolean): StoreResult<RuleId>`.
    - `CategoryChoice` is sealed: `Known(categoryId)` or `FreeText(text)`. Free text goes through `CategoryNormalizer`.
    - A rule with the same identity is replaced.
    - `recognized_name` is null.
  - `suspend fun deleteRule(id: RuleId): StoreResult<Unit>`.
- **Banks:**
  - `fun banks(): Flow<List<Bank>>`: most recently used first, then by name in Russian order, then by id.
  - `suspend fun renameBank(id, newName): StoreResult<Bank>`. A rename to the bank's own match key only updates the spelling.
  - `suspend fun deleteBank(id): StoreResult<Unit>`.
- **Months:**
  - `suspend fun bankHasRules(bankName, month): Boolean`. An unknown name gives false.
  - `suspend fun deletePastMonths(currentMonth): Int`. It counts and deletes in one transaction.
  - `suspend fun monthsWithRules(currentMonth): Set<YearMonth>`: a subset of {current, next}.
- **Overview:** `fun overview(month: YearMonth, query: String = ""): Flow<MonthOverview>`.
- `MonthOverview(month, groups: List<CategoryGroup>, banksWithoutRules: List<Bank>)`.
- `CategoryGroup(title, categoryId: String?, baseRate: Boolean, lines: List<OverviewLine>)`.
- `OverviewLine(ruleId, bank: Bank, percent, upTo, best, source)`.
- The overview is built from one SQL query, `bank LEFT JOIN cashback_rule` for the month, so a change to either table re-emits.
- Grouping, ordering and search run in Kotlin on the store dispatcher.
- `banksWithoutRules` is not filtered by the query.

#### Bank names

- Display form: trimmed, with every whitespace run collapsed to one space.
- Match key: the display form, lower-cased, with `ё` folded to `е`.
- An empty display form gives `EmptyBankName`.
- Later imports keep the first spelling.

#### Recency

- Every successful `saveImport` and `saveManualRule` makes two updates inside its write transaction:

  1. `UPDATE recency_counter SET value = value + 1 WHERE id = 1`;
  2. `UPDATE bank SET last_used = (SELECT value FROM recency_counter WHERE id = 1) WHERE id = ?`.
- Nothing else touches the counter or `last_used`.
- A failed write rolls back, so neither the counter nor any bank's recency changes.
- An internal query, `recencyCounterValue()`, exposes the counter value to tests.

#### Month validation

- A write is accepted when `target == currentMonth || target == currentMonth.plusMonth()`. Otherwise it gets `MonthNotWritable`.
- The check runs before any write.
- The store never reads the clock.

#### `saveImport`

It runs in one transaction:

1. find or create the bank;
2. delete all of the bank's rules for the month;
3. validate each entry. An entry with a blank display name, a blank unknown key, or a `categoryId` that is not in the dictionary throws an internal exception. The exception rolls the transaction back and is returned as `InvalidEntry(index)`, the index in the original list;
4. collapse the entries by identity: the higher `Percent` wins, and the first entry wins on a tie, then insert them in order;
5. bump recency (the counter and the bank).

An empty entry list clears that bank's month.

#### Overview rules

- **Display names:**
  - A known `category_id` gets its display name from `CategoryDictionary.byId`. When the id is not in the dictionary, the stored name is used.
  - Unknown rules are grouped by `category_identity`. The group title is the stored display name of the member whose bank has the lowest id.
- **Base rate:** rules with `base_rate` form the group "Всё остальное", which comes first.
- **Group order:** by title in Russian order, then by identity as a stable tie-break.
  - Russian order compares the strings lower-cased, with `ё` folded to `е`, by code point.
  - So digits come before Latin, and Latin comes before Cyrillic.
- **Line order:** percent descending (`Percent.compareTo`), then bank name in Russian order, then bank id.
- **Best offer:** `best` is true for every line whose percent equals the group maximum.
- **Search:**
  - The query is folded: lower-cased, `ё` → `е`, whitespace collapsed, trimmed. A blank query means no filter.
  - A group matches when the folded query is a substring of any of these:
    - the folded title;
    - any folded dictionary alias of its known category, the base rate included;
    - for an unknown group, the folded stored display name of any member.
  - A matching group is kept whole.

## Development Approach

- **Testing approach:**
  - TDD for the `:core` fixes: write each new test first and watch it fail on the stage 2 code.
  - Regular for `:data`: code first, then the tests in the same task.
- Complete each task fully before moving to the next.
- `:data` tests live in `data/src/commonTest` and run on the Android host and the iOS simulator (`./gradlew :data:allTests`). The Robolectric wiring test lives in `data/src/androidHostTest`.
- Code, identifiers, comments and docs are in English. Russian appears only in dictionary data, user-facing strings and test data.
- Do not commit to `master`; work on `task/s3-storage`.
- **CRITICAL: every task MUST include new/updated tests**
- **CRITICAL: all tests must pass before starting next task**

## Implementation Steps

### Task 1: Percent ordering in `:core`

**Files:**

- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackEntry.kt`
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/PercentOrderingTest.kt`
- [x] Write these tests first:
  - 10 > 9.5, 1.5 > 1.25, 0.5 < 1, 100 is the maximum, 1.125 < 1.13;
  - equal values compare as 0;
  - sorting a shuffled list gives the numeric order;
  - antisymmetry holds over a sample matrix.
- [x] Make `Percent` implement `Comparable<Percent>` with exact decimal comparison (no `Double`) and give it a KDoc.
- [x] Run `./gradlew :core:allTests`. It must pass before task 2.

### Task 2: Brightness ratio rule

**Files:**

- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/SelectionClassifier.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/SelectionClassifierTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/importing/CashbackImportTest.kt`
- Modify: `docs/parser-input.md` (the brightness section)
- [x] Write these tests first. Each must fail on the stage 2 code:
  - a two-page import with one entry on each page, at brightness 0.80 and 0.60: both entries are selected;
  - `selected(0.25, 0.40)`: both are selected (this replaces the old expectation);
  - ratio boundary: 0.20 / 0.40 gives two groups, and 0.21 / 0.40 gives one group.
- [x] Keep a minimum-gap boundary test with values that also satisfy the ratio: `selected(0.10, 0.10 + MIN_GAP)` gives `[false, true]`. Keep a just-below-gap case as well.
- [x] Add `MAX_LOW_TO_HIGH_RATIO = 0.5`, with a KDoc that gives the real-fixture numbers. Add the extra condition in `lowGroupMax` and update the class KDoc.
- [x] Confirm that the real, synthetic and import fixtures give unchanged results.
- [x] Update the brightness section of `docs/parser-input.md`.
- [x] Run `./gradlew :core:allTests`. It must pass before task 3.

### Task 3: Latin look-alike folding

**Files:**

- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CategoryKey.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/CategoryNormalizer.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/CategoryKeyTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/category/CategoryNormalizerTest.kt`
- [x] Write these tests first. Each must fail on the stage 2 code:
  - "Такcи" (with a Latin c) has the key "такси" and normalises EXACT to `taxi`;
  - each of the 12 letters, in upper and lower case, is folded inside a Cyrillic word;
  - an unknown name with a look-alike ("Сyпер бар", with a Latin y) shows a repaired display name with Cyrillic letters and preserved case;
  - the repair also applies to a name without case noise.
- [x] Write these negative tests:
  - "Duty Free" and "tutu" keep their keys and display names;
  - in a mixed name ("Кафе tutu"), only the Cyrillic word is folded;
  - a word made of digits and Latin letters only is untouched.
- [x] Add the internal look-alike table and a per-word fold helper. A word is a run of letters and digits, and it is folded only when it contains a Cyrillic letter. Use the helper in two places:
  - in `categoryKey`, on the lower-case path;
  - in `repairDisplay`, on the case-preserving path, before the case-noise logic.
- [x] Re-run the real and import fixture tests. Their results must not change.
- [x] Run `./gradlew :core:allTests`. It must pass before task 4.

### Task 4: Dictionary gaps

**Files:**

- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/CategoryData.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/CategoryDictionary.kt` (`VERSION = 2`)
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/category/CategoryDictionaryTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/category/CategoryNormalizerTest.kt`
- Modify: `docs/categories.md`
- [x] Write these tests first. Each must fail on the stage 2 code:
  - "Спорт" → `sport_goods`, "Дети" → `kids`, "Здоровье" → `medicine`, "Транспорт" → `public_transport`;
  - "Авто" and "Автомобиль" → `auto`, which is distinct from `fuel`, `car_services` and `car_parts`;
  - "Электроника и бытовая техника" → `electronics_appliances`, which is distinct from `electronics` and `home_appliances`;
  - "Красота" → `beauty_general`, while "Салоны красоты" and "Парикмахерские" → `beauty`.
- [x] Write the regression tests: "Красота и здоровье" and "Аптеки и оптика" normalise to UNKNOWN (neither EXACT nor TOLERANT).
- [x] Update the data:
  - add the aliases;
  - add the categories `auto`, `electronics_appliances` and `beauty_general`;
  - remove "Красота" from `beauty`;
  - bump `VERSION` to 2.
- [x] Update `docs/categories.md`:
  - the required merges and separations;
  - the look-alike folding, in the key description and in the display repair.
- [x] Run `./gradlew :core:allTests`, including the validation tests (unique keys, slug ids). It must pass before task 5.

### Task 5: `:data` module, schema, lazy opening and migration verification

**Files:**

- Modify: `gradle/libs.versions.toml`, `settings.gradle.kts`, `build.gradle.kts`
- Create: `data/build.gradle.kts`
- Create: `data/src/commonMain/sqldelight/ws/karmanov/mycashback/data/db/Bank.sq`, `CashbackRule.sq`, `RecencyCounter.sq`
- Create: `data/src/commonMain/sqldelight/databases/1.db` (generated and committed)
- Create: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`. At this point it holds the class shell, the internal `openDriver`/dispatcher constructor and `ensureOpen()`.
- Create: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/StoreTypes.kt` (`Bank`, `BankId`, `RuleId`, `RuleSource`, `StoreResult`, `StoreError`, `CategoryChoice`), `CategoryIdentity.kt`, `MonthCode.kt`
- Create: `data/src/androidMain/kotlin/ws/karmanov/mycashback/data/AndroidCashbackStore.kt`
- Create: `data/src/iosMain/kotlin/ws/karmanov/mycashback/data/IosCashbackStore.kt`
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/TestStore.kt` (`expect fun inMemoryDriver()`, `expect fun fileDriver(name)`, `testStore()`), with the actuals in `data/src/androidHostTest/...` and `data/src/iosTest/...`
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/SchemaTest.kt`, `LazyOpenTest.kt`, `CategoryIdentityTest.kt`, `MonthCodeTest.kt`
- Create: `data/src/androidHostTest/kotlin/ws/karmanov/mycashback/data/AndroidFactoryTest.kt` (Robolectric)
- [x] Pin these in the version catalogue, each with a short comment that gives its reason:
  - the SQLDelight plugin and libraries;
  - kotlinx-coroutines-core and kotlinx-coroutines-test;
  - Robolectric.

  Register `:data` in settings and the SQLDelight plugin in the root build.

- [x] Configure `data/build.gradle.kts`:
  - the android target: namespace `ws.karmanov.mycashback.data`, the same compile SDK, min SDK and JVM 17 settings as `:shared`, and `withHostTest {}` (with `isIncludeAndroidResources = true` if Robolectric needs it);
  - the `iosArm64` and `iosSimulatorArm64` targets;
  - the simulator device property, as in `:core`;
  - `api(project(":core"))`;
  - the dependencies: `coroutines-extensions` in commonMain, the platform drivers, coroutines-test in commonTest, and the JDBC driver plus Robolectric in androidHostTest only;
  - SQLDelight `CashbackDatabase` with `packageName`, `schemaOutputDirectory` and `verifyMigrations`;
  - `check` and `allTests` depend on `verifySqlDelightMigration`.
- [x] Write the schema as described in Architecture decisions, including the seeded one-row `recency_counter`, and add the named queries the later tasks need. Generate `1.db` with the SQLDelight schema task and commit it.
- [x] Implement the internal helpers:
  - `CategoryIdentity`: known and unknown construction that can never collide;
  - `MonthCode`: `YearMonth` ↔ `year * 100 + month`;
  - `ensureOpen()`, guarded by a mutex and run once on the store dispatcher: it calls `openDriver`, creates the schema when needed and builds `CashbackDatabase`.
- [x] Implement the platform factories. They do no I/O, and the openers do the work:
  - Android: `AndroidSqliteDriver` for `cashback.db`, with a callback that turns on foreign keys;
  - iOS: the directory parameter, the Application Support default resolved inside the opener, directory creation inside the opener, `basePath`, and `foreignKeyConstraints = true`.
- [x] Write the tests (common, run on the host and on the iOS simulator):
  - the schema opens on the in-memory driver at version 1, all three tables are present, and the recency counter starts at 0;
  - **lazy opening:**
    - building a store with a recording `openDriver` and a recording dispatcher does not call `openDriver`;
    - the first operation calls it exactly once, from inside a dispatch of the store dispatcher;
    - a second operation does not call it again;
    - collecting a flow first also opens inside the dispatcher;
  - a known id never equals an unknown key: the id `taxi` against the unknown key "taxi";
  - the `MonthCode` round trip, and ordering across a year boundary.
- [x] Write the Android wiring host test (`AndroidFactoryTest`, `@RunWith(RobolectricTestRunner::class)`):
  - `createCashbackStore(RuntimeEnvironment.getApplication())` creates no database file;
  - after one store operation, `cashback.db` exists at `context.getDatabasePath("cashback.db")` and `PRAGMA user_version` is 1;
  - `PRAGMA foreign_keys` returns 1 on the store's connection;
  - inserting a rule with a nonexistent `bank_id` through an internal query fails, which proves the foreign-key callback ran.

  The common host tests keep using JDBC.

- [x] Prove that migration verification is part of the build:
  1. temporarily add a column to a `.sq` file;
  2. run `./gradlew :data:verifySqlDelightMigration` and see it fail;
  3. revert the change;
  4. see it pass.
- [x] Run `./gradlew :data:allTests :core:allTests`. It must pass before task 6.

### Task 6: Banks, month validation and recency

**Files:**

- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`
- Create: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/BankNames.kt`, `RussianOrder.kt`
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/BankTest.kt`, `RussianOrderTest.kt`, `MonthValidationTest.kt`, `RecencyCounterTest.kt`
- [x] Implement the bank-name display form and match key, and the Russian-order comparator (lower-case, `ё` → `е`, code-point order).
- [x] Implement the internal find-or-create bank, the month validation, and the recency bump.
  - The bump increments `recency_counter` and copies its value to the bank's `last_used`.
  - It runs only inside successful write transactions.
- [x] Implement:
  - `banks()` as a `Flow`, ordered by recency descending, then Russian name, then id;
  - `renameBank`, with the typed errors;
  - `deleteBank`: an explicit rule delete plus the bank delete in one transaction. It leaves the counter untouched.

  All database work runs on the store dispatcher, after `ensureOpen()`.

- [x] Write the tests:
  - "Альфа", " альфа " and "АЛЬФА" are one bank, and the first spelling is kept;
  - an empty or whitespace-only name gives `EmptyBankName`;
  - a rename to another bank's match key gives `BankNameTaken` (no exception), and a rename to the bank's own key in a different case updates the spelling;
  - a rename does not change recency;
  - deleting a bank removes its rules;
  - Russian ordering: "ёлка" sorts as "елка", case is ignored, digits and Latin come before Cyrillic, and equal names keep a stable order;
  - month validation accepts the current and next months and rejects the previous month and next+1 with `MonthNotWritable`, including the December → January case;
  - recency:
    - an import and a manual add or update move a bank to the front;
    - reads, renames, rule deletions, cleanup and failed writes do not.
- [x] Write the counter tests (`RecencyCounterTest`):
  - **delete the newest bank, then use another:** use A, then B, then delete B, then use A. A's `last_used` is greater than the value B had, and the counter never repeats a value;
  - **delete all banks, then add one:** the counter keeps its value, and the new bank gets the next value rather than 1;
  - **reopen the database:**
    - with `fileDriver(name)`, use banks, close the store's driver, and build a new store on the same file;
    - the counter keeps its value and the bank order is unchanged;
    - the next use continues from the persisted value;
  - **rollback:** a failed save (a rejected month, or an invalid entry in task 7) leaves `recencyCounterValue()` and every `last_used` unchanged.

  Some of these tests use the writes from task 7. Write them in this task where the API already exists, and finish them in task 7.

- [x] Run `./gradlew :data:allTests`. It must pass before task 7.

### Task 7: Import save, manual rules and month support

**Files:**

- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt`
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/SaveImportTest.kt`, `ManualRuleTest.kt`, `MonthSupportTest.kt`
- Modify: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/BankTest.kt`, `RecencyCounterTest.kt` (the remaining recency and counter cases)
- [x] Implement `saveImport` as described in Architecture decisions: one transaction, entries collapsed by identity with the higher `Percent` winning, rollback with `InvalidEntry`, and the counter bump as the last step inside the transaction.
- [x] Implement `saveManualRule`. It replaces any rule with the same identity and bumps the counter inside the transaction.
  - `CategoryChoice.Known`: `UnknownCategory` when the id is not in the dictionary.
  - `CategoryChoice.FreeText`: `EmptyCategoryName` when the text is blank; otherwise the text goes through `CategoryNormalizer`, which may resolve it to a known category.
- [x] Implement `deleteRule` (`RuleNotFound`). It does not bump the counter.
- [x] Implement `bankHasRules`, `deletePastMonths` (which returns the count) and `monthsWithRules`.
- [x] Write the tests:
  - a re-import replaces both the import and the manual rules of that bank and month, and leaves other months and banks alone;
  - for duplicate identities the higher percent wins (1.5 against 1.25, 10 against 9.5), and the first entry wins on a tie;
  - an atomic failed import (a valid entry followed by an invalid one) returns `InvalidEntry` and leaves the rules, the banks, every `last_used` and the recency counter unchanged;
  - a rejected month changes nothing, the counter included;
  - manual rules: a known category, free text, free text that resolves to a known category, an update that replaces, a delete, and `recognizedName` being null;
  - deletion across a year boundary, with the current month January 2027:
    - the December 2026 rules are removed and the January and February 2027 rules stay;
    - the returned count is correct;
    - a bank left with no rules stays in `banks()`;
  - `monthsWithRules` and `bankHasRules`, including an unknown bank name.
- [x] Run `./gradlew :data:allTests`. It must pass before task 8.

### Task 8: Overview flow and search

**Files:**

- Create: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/Overview.kt` (`MonthOverview`, `CategoryGroup`, `OverviewLine`, and the internal builder)
- Modify: `data/src/commonMain/kotlin/ws/karmanov/mycashback/data/CashbackStore.kt` (`overview`)
- Create: `data/src/commonTest/kotlin/ws/karmanov/mycashback/data/OverviewTest.kt`, `OverviewSearchTest.kt`, `OverviewFlowTest.kt`
- [x] Implement the overview query (`bank LEFT JOIN cashback_rule` for the month) and the pure builder:
  - display-name resolution;
  - the base-rate group first;
  - unknown groups by key, titled from the lowest bank id;
  - group and line ordering;
  - `best` on ties;
  - `banksWithoutRules`;
  - the search filter on the folded title, the dictionary aliases and the member names.

  Build the flow as `flow { ensureOpen(); emitAll(query.asFlow().mapToList(dispatcher).map(builder)) }.flowOn(dispatcher)`.

- [x] Write the tests:
  - display names resolved from the dictionary: a row inserted directly with a stale display name for `taxi` shows "Такси", and a row with a retired id shows its stored name;
  - percent ordering with fractions, and the bank-name tie-break;
  - ties for best: all tied lines are best and the next line is not;
  - the base-rate group "Всё остальное" comes first, and only when some bank has a base rate;
  - Russian alphabetical group order with "ё";
  - unknown keys from two banks form one group whose title comes from the lowest bank id;
  - `banksWithoutRules`.
- [x] Write the search tests:
  - "кафе" finds "Кафе и рестораны";
  - "продукты" finds "Супермаркеты" by alias;
  - "ЁЛ" is folded;
  - a query that matches one member's name keeps the whole unknown group;
  - an empty query means no filter.
- [x] Write the flow tests: the flow re-emits after a saved import, a manual add, a manual update, a rule delete, a bank rename, a bank delete and `deletePastMonths`, and each emission reflects the change.
- [x] Run `./gradlew :data:allTests`. It must pass before task 9.

### Task 9: Wire `:data` into the apps

**Files:**

- Modify: `shared/build.gradle.kts` (`api(project(":data"))`)
- Modify: `shared/src/commonMain/kotlin/ws/karmanov/mycashback/ui/App.kt`
- Modify: `shared/src/iosMain/kotlin/ws/karmanov/mycashback/ui/MainViewController.kt`
- Modify: `androidApp/src/main/kotlin/ws/karmanov/mycashback/MainActivity.kt`
- Modify: `iosApp/iosApp.xcodeproj/project.pbxproj` (`-lsqlite3` in `OTHER_LDFLAGS`, both configurations)
- Modify: `shared/src/commonTest/kotlin/ws/karmanov/mycashback/ui/AppTitleTest.kt` (only if the signature change needs it)
- [x] Change the signature to `App(store: CashbackStore)`. The screen stays visually identical and runs a single `LaunchedEffect(store) { store.banks().first() }`. That read opens the database on the store dispatcher (`Dispatchers.IO`), never on the UI thread.
  - `MainActivity` creates the store with `createCashbackStore(applicationContext)`, which only captures the context. It holds the store in a property and does no database I/O in `onCreate`.
  - `MainViewController` creates the store with `createCashbackStore()`, which does no file-system work.
- [x] Add `-lsqlite3` to the iOS app link flags. Make sure `:shared`'s iOS test binaries link, adding `linkerOpts` if needed.
- [x] Build:
  - `./gradlew :androidApp:assembleDebug`;
  - the iOS app with `xcodebuild` for the simulator, as described in the README.

  Launch the iOS app with `simctl` and confirm that the process is still running after a few seconds.

- [x] Run `./gradlew allTests`. It must pass before task 10.

### Task 10: Verify acceptance criteria

- [x] Run `./gradlew allTests` (`:core`, `:data` and `:shared` on the host and the iOS simulator, plus the Robolectric wiring test). Confirm that `verifySqlDelightMigration` ran.
  - Result: passed with `--rerun-tasks`; `:data:verifySqlDelightMigration` ran. Counts: `:core` 299 on the JVM and 299 on the iOS simulator; `:data` 115 on the Android host (Robolectric `AndroidFactoryTest` included) and 111 on the iOS simulator; `:shared` 1 on the Android host and 2 on the iOS simulator. No failures.
- [x] Check the dependency rules:
  - `./gradlew :core:dependencies` shows no `:data`, SQLDelight, Android or Compose artifacts;
  - `./gradlew :data:dependencies` shows no Compose artifacts.
  - Result: `:core` has no `:data`, SQLDelight, androidx/Android or Compose artifacts; `:data` has no Compose artifacts.
- [x] Check that no networking or analytics library is pulled in, using the resolved dependency graphs including transitive dependencies:
  1. Run `./gradlew :data:dependencies` and `./gradlew :shared:dependencies` for these configurations:
     - the Android runtime classpath (for example `androidRuntimeClasspath`; take the exact name from the configuration list the task prints);
     - the iOS link configurations `iosArm64CompileKlibraries` and `iosSimulatorArm64CompileKlibraries`.
  2. Run `./gradlew :androidApp:dependencies --configuration releaseRuntimeClasspath`.
  3. Collect every resolved `group:artifact` and check each one against an allowlist: Kotlin stdlib, kotlinx-coroutines, kotlinx-datetime, kotlinx-serialization, SQLDelight, `androidx.*`, touchlab sqliter/stately, JetBrains Compose, and the project modules.
  4. Confirm that none matches okhttp, ktor, retrofit, volley, cronet, grpc, firebase, crashlytics, play-services, analytics, sentry, bugsnag or appcenter.
  5. Report any artifact that is not on the allowlist, with the path that brings it in.
  - Result: 246 unique artifacts across the 7 graphs, no denylist match. Off the allowlist, all of them transitive and none networking or analytics: `org.jetbrains.kotlinx:atomicfu*` (via kotlinx-coroutines-core, the only one that reaches `:data`); `org.jetbrains.androidx.lifecycle:*`, `org.jetbrains.androidx.savedstate:*`, `org.jetbrains.androidx.navigationevent:*` and `org.jetbrains.skiko:*` (via `org.jetbrains.compose.ui:ui`); `com.google.guava:listenablefuture` (via `androidx.core:core`); `org.jspecify:jspecify` (via `androidx.collection`); `org.jetbrains:annotations` (via kotlin-stdlib).
- [x] Check the Android permissions: the merged manifest and `aapt dump permissions` of the debug APK list no `android.permission.INTERNET`.
  - Result: no `android.permission.INTERNET`. The only entries are `ws.karmanov.mycashback.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (androidx.core) and `android.permission.DUMP` guarding the profileinstaller receiver.
- [x] As a supplementary check only, run `otool -L` on the iOS app binary. It should show only system libraries, `libsqlite3` among them. `Shared` is static, so this check cannot see Kotlin dependencies; the dependency-graph check above is the authoritative one.
  - Result: `iosApp` links `iosApp.debug.dylib` and libSystem. `iosApp.debug.dylib` links only `/usr/lib` and `/System/Library/Frameworks` libraries, `/usr/lib/libsqlite3.dylib` included.
- [x] Run `git status` and confirm that `1.db` is committed and that no generated build output is tracked.
  - Result: `data/src/commonMain/sqldelight/databases/1.db` is tracked; no `build/`, `.gradle/`, `.kotlin/` or DerivedData path is tracked.
- [x] The project has no linter or coverage tool. Instead, confirm that every operation and ordering rule in the ticket has a named test.
  - Result: each rule has a named test. Percent ordering: `PercentOrderingTest`. Ratio rule: `aLowGroupAtExactlyTheRatioSplits` / `aLowGroupJustAboveTheRatioIsOneGroup`. Folding: `CategoryKeyTest`, `CategoryNormalizerTest`. Dictionary v2: `stageThreeGapsMatchExactly`, `CategoryDictionaryTest`. Store: `SaveImportTest`, `ManualRuleTest`, `BankTest`, `MonthValidationTest`, `MonthSupportTest`, `RecencyCounterTest`, `OverviewTest`, `OverviewSearchTest`, `OverviewFlowTest`, `RussianOrderTest`, `CategoryIdentityTest`, `MonthCodeTest`, `LazyOpenTest`, `SchemaTest`, `AndroidFactoryTest`, `StoreWiringTest`.

### Task 11: Update documentation

- [x] Update `README.md`:
  - add `:data` to the module table;
  - note that `:shared` now exposes `:data`;
  - list the new dependencies and their reasons, Robolectric as test-only included;
  - change the test command to `./gradlew allTests` and describe what `:data` covers;
  - document the iOS link flag `-lsqlite3`.
- [x] Create `docs/storage.md` with:
  - the API overview;
  - the schema: tables, columns, month encoding, category identity, the `recency_counter` table and the constraints;
  - the database location per platform, lazy opening on the store dispatcher, and the iOS directory parameter for a later App Group move;
  - the month rules as the store implements them: writable months, the caller-supplied current month, `deletePastMonths` and `monthsWithRules`;
  - the bank match key and the persistent recency counter;
  - the overview ordering, best-offer marking and search;
  - how to add a migration: add `N.sqm`, change the `.sq` files, generate `N+1.db` and run `verifySqlDelightMigration`.
- [x] Update the README's `docs/` list and cross-link `docs/import.md` to `docs/storage.md`. Make these changes in the files that hold the content, since the project has no AGENTS.md or CLAUDE.md.

## Post-Completion

- Launch the Android app on an emulator or device and the iOS app on the simulator, and visually confirm the "My Cashback" placeholder screen.
- Open a PR from `task/s3-storage` to `master`.
