# Local storage

The `:data` module (package `ws.karmanov.mycashback.data`) stores banks and their monthly cashback rules in SQLite through SQLDelight, on Android and iOS. It enforces the month rules and exposes the overview the main screen needs as a `Flow`. The rules it stores come from the [import pipeline](import.md) (`ImportedEntry`) or are entered by hand.

`:data` depends on `:core` (`api`), kotlinx-coroutines and SQLDelight. It has no Compose and no networking. Its targets are `android` (a KMP Android library) plus `iosArm64` and `iosSimulatorArm64`. `:shared` exposes it as an `api` dependency.

## API

Everything goes through one class, `CashbackStore`. Create it with the platform factory:

```kotlin
createCashbackStore(context: Context): CashbackStore          // androidMain
createCashbackStore(directory: String? = null): CashbackStore // iosMain
```

### Results and errors

Expected failures are returned, never thrown. Only an unexpected driver failure throws.

```kotlin
sealed class StoreResult<out T> { Ok(value: T); Err(error: StoreError) }
```

| `StoreError` | When |
|---|---|
| `MonthNotWritable(target, current)` | The target month is neither the current month nor the next one. |
| `EmptyBankName` | The bank name is empty after trimming. |
| `BankNameTaken(other: Bank)` | A rename would give the bank the match key of another bank. |
| `BankNotFound(id)` | No bank has this id. |
| `RuleNotFound(id)` | No rule has this id. |
| `UnknownCategory(id)` | A manual rule names a category id that is not in `CategoryDictionary`. |
| `EmptyCategoryName` | A free-text category of a manual rule is empty after normalisation. |
| `InvalidEntry(index)` | The import entry at `index` cannot be stored. Nothing from the import is saved. |

A failed write changes nothing. Every write runs in one transaction, and a rejected write rolls back the whole transaction, including bank creation and recency.

### Writes

| Function | What it does |
|---|---|
| `suspend fun saveImport(bankName, month: YearMonth, currentMonth: YearMonth, entries: List<ImportedEntry>): StoreResult<Bank>` | Replaces every rule (imported or manual) that the bank has for `month` with `entries`. See [Saving an import](#saving-an-import). |
| `suspend fun saveManualRule(bankName, month, currentMonth, category: CategoryChoice, percent: Percent, upTo: Boolean): StoreResult<RuleId>` | Adds a hand-made rule, replacing the bank's rule for the same category identity in that month. `recognized_name` is null. |
| `suspend fun deleteRule(id: RuleId): StoreResult<Unit>` | Deletes one rule. |

`CategoryChoice` is `Known(categoryId)` or `FreeText(text)`. Free text goes through `CategoryNormalizer.normalize` (see [Category dictionary](categories.md#normaliser)), so it can resolve to a dictionary category. A manual rule is the base rate when its category resolves to `CategoryDictionary.BASE_RATE_ID`.

### Banks

| Function | What it does |
|---|---|
| `fun banks(): Flow<List<Bank>>` | Every bank: the most recently used first, then by name in [Russian order](#russian-order), then by id. It re-emits whenever a bank is added, renamed, deleted or used. |
| `suspend fun renameBank(id: BankId, newName: String): StoreResult<Bank>` | Renames the bank to the display form of `newName`. A rename to the bank's own match key only changes the spelling. Recency does not change. |
| `suspend fun deleteBank(id: BankId): StoreResult<Unit>` | Deletes the bank and all its rules. The rules are deleted explicitly in the same transaction, so the delete does not depend on foreign-key enforcement. The recency counter is left untouched. |

`Bank(id: BankId, name: String)`. `BankId` and `RuleId` are value classes over the row id.

### Months

| Function | What it does |
|---|---|
| `suspend fun bankHasRules(bankName, month): Boolean` | Whether the bank, compared by match key, has any rule for `month`. An empty or unknown name gives false. This is the input of `importMonthChoice` in `:core`. |
| `suspend fun deletePastMonths(currentMonth): Int` | Deletes every rule of a month before `currentMonth` and returns how many were deleted. It counts and deletes in one transaction. Banks are kept, even when they are left with no rules. |
| `suspend fun monthsWithRules(currentMonth): Set<YearMonth>` | Which of `currentMonth` and the next month have at least one rule of any bank. |

### Overview

```kotlin
fun overview(month: YearMonth, query: String = ""): Flow<MonthOverview>

MonthOverview(month, groups: List<CategoryGroup>, banksWithoutRules: List<Bank>)
CategoryGroup(title, categoryId: String?, baseRate: Boolean, lines: List<OverviewLine>)
OverviewLine(ruleId, bank: Bank, percent: Percent, upTo, best, source: RuleSource)
```

`RuleSource` is `IMPORT` or `MANUAL`. See [Overview rules](#overview-rules) for the grouping, ordering and search rules.

## Schema

The schema is version 1. It lives in `data/src/commonMain/sqldelight/ws/karmanov/mycashback/data/db/*.sq`, and SQLDelight generates `CashbackDatabase` in `ws.karmanov.mycashback.data.db`. The SQL dialect is the SQLDelight default, SQLite 3.18, because that is the SQLite version Android 8 (min SDK 26) ships. So the schema and queries use no UPSERT, no window functions and no `RENAME COLUMN`.

### `bank`

| Column | Definition |
|---|---|
| `id` | `INTEGER PRIMARY KEY AUTOINCREMENT`, so ids are never reused, even after a delete. |
| `name` | `TEXT NOT NULL`, non-empty after trimming. The display form of the name. |
| `match_key` | `TEXT NOT NULL UNIQUE`, non-empty after trimming. See [Bank names](#bank-names). |
| `last_used` | `INTEGER NOT NULL DEFAULT 0`: the recency counter value from the bank's last use. See [Recency](#recency). |

### `cashback_rule`

| Column | Definition |
|---|---|
| `id` | `INTEGER PRIMARY KEY AUTOINCREMENT`. |
| `bank_id` | `INTEGER NOT NULL REFERENCES bank (id) ON DELETE CASCADE`. |
| `month` | `INTEGER NOT NULL`, the month code `year * 100 + month` (December 2026 is `202612`). Codes sort and compare in calendar order across year boundaries, so "every month before X" is `month < code(X)`. |
| `category_identity` | `TEXT NOT NULL`, non-empty. See [Category identity](#category-identity). |
| `category_id` | `TEXT`, the dictionary id; null for an unknown category. When set, it is non-empty. |
| `display_name` | `TEXT NOT NULL`, non-empty. The name shown for the rule. |
| `recognized_name` | `TEXT`, nullable. The name as OCR read it; null for a manual rule. |
| `percent` | `TEXT NOT NULL`, non-empty. The canonical `Percent` string, such as `"1.5"`. |
| `up_to` | Boolean (`INTEGER` 0 or 1). Whether the rate was "до N%". |
| `base_rate` | Boolean (`INTEGER` 0 or 1). Whether this is the base rate for all other purchases. |
| `source` | `TEXT NOT NULL`, `CHECK (source IN ('import', 'manual'))`. |

Constraints and indexes:

- `UNIQUE (bank_id, month, category_identity)`: a bank has at most one rule per category in a month;
- the index `cashback_rule_month` on `month`;
- `CHECK` constraints on the non-empty text columns and on the two booleans.

### `recency_counter`

A one-row table:

| Column | Definition |
|---|---|
| `id` | `INTEGER PRIMARY KEY CHECK (id = 1)`. |
| `value` | `INTEGER NOT NULL CHECK (value >= 0)`. |

`RecencyCounter.sq` seeds the single row `(1, 0)` with an `INSERT`, so `Schema.create` creates it. The counter is independent of the bank rows.

### Category identity

`category_identity` is what makes two rules of one bank and month the same category:

- a known category is `"id:" + categoryId`;
- an unknown one is `"key:" + categoryKey`, the `ImportedEntry.key` or the key of the normalised free text.

The prefixes make a collision impossible, even when an id and a key are spelled the same. Both kinds are built by one internal value type, `CategoryIdentity`.

Rules do not record the dictionary version. A known rule's title always comes from the current dictionary. An unknown rule keeps its `key:` identity and stored name after a dictionary update, even if the new version would match it.

### Foreign keys

Each platform opener turns on foreign-key enforcement: Android in the driver callback's `onConfigure`, iOS through `foreignKeyConstraints = true`. Deleting a bank still deletes its rules explicitly, so correctness never depends on the pragma.

## Database location and opening

| Platform | File | Directory |
|---|---|---|
| Android | `cashback.db` | The app's private database directory (`Context.getDatabasePath`). |
| iOS | `cashback.db` | The `directory` argument of `createCashbackStore`, or `Library/Application Support/MyCashback` when it is null. |

The database is opened lazily:

- The factories do no I/O. The Android factory only keeps `context.applicationContext`. The iOS factory does no file-system work.
- The first operation, a suspend call or the first collection of a flow, opens the database on the store dispatcher, `Dispatchers.IO`. An internal `ensureOpen()`, guarded by a `Mutex`, runs exactly once. It builds the driver, creates the directory on iOS, creates the schema when the driver has not, turns on foreign keys and constructs `CashbackDatabase`. If opening fails, the driver is closed and nothing is kept, so the next operation tries again.
- Every later operation runs on the same dispatcher, and flows are built with `flowOn` on it. Nothing touches the database on the UI thread.
- The apps call the factory at launch: on Android `MyCashbackApplication` creates one store per process and `MainActivity` takes it from there, so a recreated Activity reuses the same driver; on iOS `MainViewController` creates it. The placeholder screen runs one read, `banks().first()`, in a `LaunchedEffect`. That read is what opens the database, and it proves that the app links against the platform SQLite driver.

The iOS `directory` parameter exists so that a later stage can move the database into an App Group container, for example to share it with an extension, without changing the API.

On iOS the SQLDelight native driver links against the system SQLite. `Shared` is a static framework, so the app target passes `-lsqlite3` in `OTHER_LDFLAGS`, and `:shared` passes it to its own test executables.

## Month rules

The store implements the month rules. It never reads the clock: every call that depends on the date takes `currentMonth` from the caller.

- **Writable months:** a write to `month` is accepted only when `month == currentMonth` or `month == currentMonth.plusMonth()`. Otherwise it gets `MonthNotWritable(target, current)`. The check runs before any database work, and the name check runs with it.
- **Past months:** `deletePastMonths(currentMonth)` removes every rule with a month before `currentMonth`. The caller decides when to run it.
- **Months with rules:** `monthsWithRules(currentMonth)` is a subset of {current, next}. It tells the main screen which months have something to show.
- **Choosing the import month:** `bankHasRules(bankName, month)` feeds `importMonthChoice(today, bankHasCurrentMonthCategories)` in `:core` (`ws.karmanov.mycashback.core.month`).

## Banks and recency

### Bank names

- **Display form:** the name trimmed, with every whitespace run collapsed to one space. An empty display form gives `EmptyBankName`.
- **Match key:** the display form lower-cased, with `ё` folded to `е`. "Альфа", " альфа " and "АЛЬФА" are the same bank.
- An import or a manual rule finds the bank by match key and creates it when there is none. An existing bank keeps its first spelling, so a later import as "АЛЬФА" does not rename "Альфа".
- `renameBank` fails with `BankNameTaken` when another bank has the new match key.

### Recency

`banks()` lists the most recently used bank first. "Used" means a successful `saveImport` or `saveManualRule` for the bank. The order is persistent and does not depend on the clock:

1. Every successful import or manual rule runs, as the last step of its transaction:

   ```sql
   UPDATE recency_counter SET value = value + 1 WHERE id = 1;
   UPDATE bank SET last_used = (SELECT value FROM recency_counter WHERE id = 1) WHERE id = ?;
   ```
2. Nothing else touches the counter or `last_used`. Renames, rule deletes, bank deletes and `deletePastMonths` leave recency as it is.
3. A failed write rolls back, so neither the counter nor any bank's recency changes.
4. The counter only grows. Deleting banks, even all of them, never lowers or resets it, so a bank created later still sorts after the ones used after it.

Banks with the same `last_used`, such as never-used banks at `0`, are ordered by name in Russian order, then by id.

## Saving an import

`saveImport` runs in one transaction:

1. check the month and the bank name;
2. find or create the bank;
3. delete all the bank's rules for the month, imported and manual;
4. validate each entry: a blank display name, an unknown entry with a blank key, or a `categoryId` that is not in the dictionary rejects the whole import with `InvalidEntry(index)`, the index of the first bad entry in `entries`;
5. collapse the entries by category identity: the higher `Percent` wins, and the first entry wins a tie;
6. insert the remaining entries in order, with `source = 'import'`;
7. bump recency.

`saveImport` stores every entry it is given. It does not read `ImportedEntry.selected` and does not store `match`, so the caller passes only the entries the user confirmed and drops the unselected (dimmed) ones itself. The `base_rate` flag comes from the category id (`categoryId == CategoryDictionary.BASE_RATE_ID`), not from `ImportedEntry.baseRate`.

An empty entry list clears the bank's month and still counts as a use. The import pipeline keeps the same category with two percents as two entries (see [Import pipeline](import.md#pipeline)). The store keeps one rule per category, the higher percent.

## Overview rules

`overview(month, query)` is built from one SQL query, `bank LEFT JOIN cashback_rule` for the month. Any change to either table, whether an import, a manual rule, a delete, a rename or `deletePastMonths`, re-emits it. Grouping, ordering and search run in Kotlin on the store dispatcher.

### Groups

- Every base-rate rule (`base_rate`) goes into one group, "Всё остальное" (`baseRate = true`). It comes first when it exists.
- The other rules are grouped by `category_identity`.
- **Title:** for a known category, the display name from `CategoryDictionary.byId`. For an unknown category, or a known id that is no longer in the dictionary, the title is the stored display name of the member whose bank has the lowest id.
- **Group order:** the base-rate group, then by title in Russian order, then by identity as a stable tie-break.
- **Line order:** percent descending (`Percent.compareTo`), then bank name in Russian order, then bank id.
- **Best offer:** `best` is true for every line whose percent equals the group's highest percent. Tied lines are all best.
- `banksWithoutRules` lists the banks that have no rule in the month, in the order of `banks()`.

### Russian order

Strings are compared lower-cased, with `ё` folded to `е`, by Unicode code point. So "ёлка" sorts as "елка", case is ignored, digits come before Latin letters, and Latin letters come before Cyrillic ones.

### Search

- The query is folded: lower-cased, `ё` → `е`, whitespace runs collapsed, trimmed. A blank query keeps every group.
- A group matches when the folded query is a substring of any of these:
  - the folded title;
  - a folded dictionary alias of its known category, the base rate included;
  - for an unknown group, the folded stored display name of any member.
- A matching group is kept whole, with all its lines.
- `banksWithoutRules` is never filtered by the query.

## Migrations

SQLDelight checks the schema and its migrations at build time:

- `schemaOutputDirectory` is `data/src/commonMain/sqldelight/databases`. The generated `1.db` is committed.
- `verifyMigrations = true`. `verifySqlDelightMigration` is wired into `check` and into `:data:allTests`, so `./gradlew allTests` runs it.
- On Android and iOS, the driver creates or migrates the schema when it opens the file, using `PRAGMA user_version`. A bare driver, such as JDBC in the host tests, leaves a new file at `user_version` 0; `CashbackStore` then creates the schema itself. The host tests never open an older schema, so the store does not migrate.

To change the schema from version N to N+1:

1. Add `data/src/commonMain/sqldelight/ws/karmanov/mycashback/data/db/N.sqm` with the SQL that migrates a version N database to N+1. For example, the first migration is `1.sqm`. Keep to SQLite 3.18: no `RENAME COLUMN`, so recreate and copy a table instead.
2. Change the `.sq` files so that their `CREATE` statements describe the new schema. A fresh install creates the schema from them.
3. Generate the new schema file and commit it:

   ```sh
   ./gradlew :data:generateCommonMainCashbackDatabaseSchema
   ```

   This writes `data/src/commonMain/sqldelight/databases/<N+1>.db`. Keep the older `.db` files: the verification applies the migrations to each one and compares the result with the schema the `.sq` files create.
4. Run `./gradlew :data:verifySqlDelightMigration`, or `./gradlew allTests`, which includes it.
5. Add a test that opens a version N database through `fileDriver` and checks the migrated data.

## Tests

The `:data` tests are in `data/src/commonTest` and run on the Android host and on the iOS simulator (`./gradlew :data:allTests`):

- On the host, `inMemoryDriver()` and `fileDriver(name)` use the JDBC SQLite driver. On iOS, they use `NativeSqliteDriver` in memory or with a temporary `basePath`. `fileDriver` is used for the reopen test.
- `testStore()` builds the store on a test dispatcher.
- The tests cover the schema and `user_version` (`SchemaTest`), lazy opening (`LazyOpenTest`), the month code, category identity and Russian order, banks and renames (`BankTest`), month validation and the month functions, imports and manual rules, the recency counter, and the overview with its flow and search.
- `data/src/androidHostTest/.../AndroidFactoryTest.kt` runs under Robolectric. It calls the real `createCashbackStore(context)` and opens the schema through `AndroidSqliteDriver`, including the foreign-key callback.
