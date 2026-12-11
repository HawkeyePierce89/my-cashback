# Parser hardening, category dictionary and import pipeline (stage 2)

## Overview

All of this stage stays inside `:core`, which remains pure Kotlin. There are three parts:

1. Fix the parser limitations found in the stage 1 acceptance review:
   - names wrapped onto two or three lines;
   - generic words ("Кэшбэк") next to a percentage;
   - monetary limits and condition suffixes inside a name;
   - selection decided across all screenshots of one import;
   - two-letter names that are dictionary aliases.
2. Add a built-in, versioned category dictionary (at least 60 canonical categories, including a special base-rate category) and a normaliser. The normaliser maps a recognised name to a canonical category by exact or tolerant match, or marks it unknown, and repairs the displayed name.
3. Add one public entry point that turns the OCR pages of one import into the final list for the confirmation screen.

## Context

- Stage 1 code is in `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/`:
  - `CashbackParser.kt`: the pipeline, `ParsedEntry`, `parsedEntries`, `readingOrder`, `mergeImports`.
  - `LineClassifier.kt`: sanitising, segments, `SegmentKind`, `NOISE_PHRASES`, `MIN_CANDIDATE_LETTERS`, `editDistance`. Name extraction trims separators (`-–—:•·`) from name edges, so a trailing line-break hyphen is lost in the extracted name today.
  - `LinePairing.kt`, `ColumnRegions.kt`, `PercentMatcher.kt`, `SelectionClassifier.kt`.
  - `CategoryKey.kt`: the public `categoryKey`.
  - `BaseRate.kt`: `BASE_RATE_KEYS`, `isBaseRate`.
  - `CashbackEntry.kt`: `CashbackEntry` and the public `Percent`.
  - `OcrInput.kt`: the public `OcrPage`, `OcrLine`, `Box`.
- Tests are in `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/`:
  - unit tests per class;
  - `ParserTestSupport.kt` (`pxLine`, `pxPage`, `syntheticPage`, `PageAnalysis`);
  - `fixtures/` (`FixtureModel.kt`, `FixtureFormatTest.kt`, `RealFixturesTest.kt`, `SyntheticFixturesTest.kt`).
- Fixtures are in `core/fixtures/real/` (3 shots × vision/paddle plus `*.expected.json`) and `core/fixtures/synthetic/` (15 cases). `:core:generateTestFixtures` embeds every `core/fixtures/**/*.json` into commonTest, so a new subdirectory is picked up automatically.
- Nothing outside `:core` uses the parser: `:shared` and the apps do not reference it. `CashbackParser` and `CashbackEntry` can therefore be made internal safely.
- Check against existing fixtures: the continuation rule from the ticket matches only three line pairs in all current fixtures:
  - `noise-mix`: "Только по кредитной карте" / "Начисляется раз в месяц";
  - `rows-selectable` vision: "2% Все покупки" / "Только по кредитной карте •";
  - `tiles-2col` vision: "Ваши категории" / "в декабре".

  In each pair one side is noise, so no stage 1 expectation changes.
- Combined import of `rows-dark` and `tiles-2col`: entry brightness spans 0.70–0.89 (vision) and 0.70–0.84 (paddle). This is one group, so every entry stays selected.
- Build: `./gradlew :core:allTests :shared:allTests`, with `JAVA_HOME` set to the Android Studio JBR (`/Applications/Android Studio.app/Contents/jbr/Contents/Home`). The project has no linter and no coverage tool, and none may be added.
- Dependencies: none new. Only Kotlin stdlib `Regex` and collections are used.

## Architecture decisions

- **Packages:**
  - `ws.karmanov.mycashback.core.category`: `Category`, `CategoryDictionary`, the dictionary data, `CategoryNormalizer`, `MatchKind`, `NormalizedName`.
  - `ws.karmanov.mycashback.core.importing`: `CashbackImport`, `ImportedEntry`.
  - The parser imports the dictionary, both for the base-rate keys and for the two-letter alias check. `categoryKey` stays where it is (public, `core.parser`).
- **Public API:**
  - `CashbackImport.entries(pages: List<OcrPage>): List<ImportedEntry>`.
  - `ImportedEntry(categoryId: String?, displayName, recognizedName, key, percent: Percent, upTo, selected, baseRate, match: MatchKind)`.
  - `CategoryNormalizer.normalize(recognized: String): NormalizedName`.
  - `CategoryDictionary` (`VERSION`, `categories`, `BASE_RATE_ID`, `byId`).
  - `CashbackParser` and `CashbackEntry` become `internal` (task 5).
  - `mergeImports` is removed in task 6, in the same task that ports its tests to the import pipeline. Its first-wins behaviour is then owned and tested by the import pipeline.
- **Dictionary data:**
  - A Kotlin list in `CategoryData.kt`: `Category(id, displayName, aliases)`.
  - The display name is always included among the aliases.
  - An alias index `key -> Category` is built lazily.
  - `CategoryDictionary.VERSION = 1`, with a comment that it must be bumped on any data change.
  - Identifiers match `^[a-z][a-z0-9]*(_[a-z0-9]+)*$`.
- **Base rate:**
  - The `base_rate` category, display name "Всё остальное".
  - Its aliases are exactly the stage 1 `BASE_RATE_KEYS` spellings.
  - `BaseRate.kt` is deleted. The parser-level `isBaseRate(key)` stays as an internal one-liner that checks the dictionary's base-rate alias keys, so the stage 1 parser behaviour and tests are unchanged.
- **Tolerant match:**
  - Each alias with the same word count gets a score and an allowance. The allowance comes from L = the smaller letter count of the input and that alias.
  - A category's score is its smallest alias score. The category is "within allowance" if any alias that reaches that score is within its own allowance.
  - Accept only when exactly one category has the global smallest score and it is within allowance.
- **Display repair for unknown names:**
  - Words are whitespace-separated. Only letters decide the casing.
  - "Case noise" means some word has an uppercase letter after its first letter while not all of its letters are uppercase.
  - When there is case noise, every word is lower-cased except words whose letters were all uppercase and number 2–4. Then the first letter of the whole name is capitalised.
  - Single-letter capital words ("И" in "КАфЕ И РЕСТОРАНЫ") are lower-cased, because a single letter is not an abbreviation. This narrows the ticket's "at most four letters" to 2–4 letters on purpose.
- **Continuation:**
  - A new step, `NameContinuation`, runs after classification and the column layout, and before pairing.
  - The column layout is computed once on the unmerged segments. A merged segment inherits the shared region of its fragments, so stage 1 layouts are untouched when nothing merges.
  - Merging works on the already extracted name fragments, not on the raw segment texts: the `name` of each `NameCandidate` or `Entry` fragment, top to bottom, joined with one space. The percentage and the upTo flag are carried separately from the single percentage-bearing fragment, wherever it sits in the chain.
  - Line-break hyphen: `NameCandidate` and `Entry` gain `endsWithHyphen`. It is true when the name part, before separator trimming, ends with a hyphen right after a letter. It works for "Развле-", "5% Развле-" and "Развле- 5%" alike, because it looks at the name slice and not at the end of the line. At the boundary between two name fragments, when the upper fragment has `endsWithHyphen`, the fragments are joined with no space (the hyphen is already gone from the extracted name). A merged fragment takes `endsWithHyphen` from its lowest fragment.
  - The merged kind is built directly: `Entry(joinedName, categoryKey(joinedName), percent, upTo)` when the chain has a percentage-bearing fragment, otherwise `NameCandidate(joinedName, key)`. Fragments were already stripped of limits and conditions by the classifier, so no re-classification is needed. The rect is the union of the fragments, the brightness is the mean of the values present, and the confidence is the minimum.
  - A chain has at most 3 lines and at most one percentage-bearing fragment. Bare percentages and noise never take part.
  - When several lower fragments qualify, the smallest gap wins, then the smallest alignment offset.
  - `SegmentKind.Entry` gains `nameRect`: the slice of the segment box holding the name part. This gives the second alignment measure the ticket requires.
- **Selection across pages:**
  - `CashbackParser.parsePages(pages)` parses each page into reading-ordered `ParsedEntry` lists and concatenates them in page order.
  - It runs `SelectionClassifier.selected` once over all entries and returns entries without dedupe.
  - `parse(page)` = `parsePages(listOf(page)).distinctBy { key to percent }`, which is identical to stage 1 for one page.
- **Pipeline:**
   1. `parsePages`;
   2. normalise each entry; `baseRate` = the resolved category is `base_rate`;
   3. dedupe by identity: `(categoryId, percent)` when known, `("?" + key, percent)` when unknown. The first entry wins.
- **Import fixtures:** a new `core/fixtures/imports/<case>.json` holds `description`, `pages` (synthetic inputs without `entries`) and the expected import-level `entries`: `categoryId`, `displayName`, `recognizedName`, `percent`, `upTo`, `selected`, `baseRate`, `match`.
- **Real-fixture category mapping:** asserted in a Kotlin test table. The hand-written `*.expected.json` stay as parser-level expectations and are unchanged.
- **Regex:** limits and conditions are matched case-insensitively. Word boundaries are checked explicitly with `isLetterOrDigit`, not with `\b`, because Cyrillic handling of `\b` differs between JVM and Native.

## Development Approach

- **Testing approach**: TDD for the parser-hardening cases. Write the fixture or test with the required result first and see it fail on the current code. Regular for the dictionary and normaliser.
- Complete each task fully before moving to the next.
- Thresholds and word lists are named constants with a KDoc saying what they protect against.
- Code, identifiers, comments and docs are in English. Russian appears only in dictionary data and test data.
- **CRITICAL: every task MUST include new/updated tests**
- **CRITICAL: all tests must pass before starting next task**

## Implementation Steps

### Task 1: Category dictionary

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/Category.kt`
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/CategoryDictionary.kt`
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/CategoryData.kt`
- Delete: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/BaseRate.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackParser.kt` (the `isBaseRate` source)
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/category/CategoryDictionaryTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/BaseRateTest.kt`
- [ ] Define `Category(id: String, displayName: String, aliases: List<String>)` and `CategoryDictionary`:
  - `VERSION`, `categories`, `BASE_RATE_ID = "base_rate"`, `byId(id)`;
  - internal `byAliasKey(key): Category?` and `isAliasKey(key)`;
  - internal `baseRateKeys`;
  - the alias index built lazily via `categoryKey`.
- [ ] Write the dictionary data: at least 60 categories (list in the appendix), with the alias spellings the listed banks use. Required merges:
  - restaurants: "Рестораны", "Рестораны и кафе", "Кафе";
  - clothes: "Магазины одежды", "Одежда";
  - medicine: "Медицинские услуги", "Медицинские клиники", "Здоровье и медицина";
  - telecom: "Связь", "Мобильная связь", "Интернет и ТВ", "Связь, интернет и телевидение", "ТВ";
  - supermarkets: "Продукты", "Продуктовые магазины";
  - fuel: "Топливо", "Заправки";
  - railway: "ЖД", "Ж/д", "Ж/Д", "ЖД билеты".
- [ ] Keep these separate: fast food, pharmacies, car services, car parts, hotels, air and railway tickets, taxi. Do not list "Туту Отели".
- [ ] Move the stage 1 base-rate spellings into `base_rate` (display name "Всё остальное"). The parser's `isBaseRate` now reads `CategoryDictionary.baseRateKeys`. Delete `BaseRate.kt`.
- [ ] Validation tests:
  - at least 60 categories;
  - unique ids matching the slug pattern;
  - no empty alias (raw or key);
  - no alias key in two categories;
  - each display name is an alias of its own category;
  - every alias resolves to its own category through the index.
- [ ] Tests for every required merge and non-merge at the key level, and for the two-letter alias keys `жд`, `тв`.
- [ ] Keep `BaseRateTest`'s stage 1 assertions passing, with the key list now taken from the dictionary.
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 2.

### Task 2: Normaliser

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/category/CategoryNormalizer.kt`
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/category/CategoryNormalizerTest.kt`
- [ ] Define the types:
  - `enum class MatchKind { EXACT, TOLERANT, UNKNOWN }`;
  - `data class NormalizedName(category: Category?, displayName: String, recognizedName: String, key: String, match: MatchKind)`, where `key` is `categoryKey(recognizedName)`.
- [ ] Exact match: alias-index lookup by `categoryKey`.
- [ ] Tolerant match, as in Architecture decisions:
  - per-position word Levenshtein, reusing the internal `editDistance`;
  - allowance by L: 0 for L < 6, 1 for 6..11, 2 for ≥ 12;
  - unique-best-category rule; a tie means unknown.
  - Named constants: `TOLERANCE_SHORT_MAX_LETTERS = 5`, `TOLERANCE_MEDIUM_MAX_LETTERS = 11`, and the allowances.
- [ ] Known category: `displayName` = the dictionary display name; `recognizedName` is kept as is.
- [ ] Unknown category: the case-noise display repair (2–4-letter all-caps words kept, first letter capitalised). Without case noise the name is displayed exactly as recognised.
- [ ] Tests:
  - every required merge and non-merge through `normalize`;
  - "ИсКкусство" → art (TOLERANT);
  - "Медицинскне клиники" → medicine (TOLERANT);
  - "Все покупкки" → base_rate (TOLERANT);
  - each threshold boundary: L = 5 with distance 1 rejected; L = 6 with 1 accepted and 2 rejected; L = 11 with 2 rejected; L = 12 with 2 accepted and 3 rejected;
  - a missing word → unknown;
  - word reorder → unknown;
  - a tie between two categories → unknown, using a crafted input equidistant from two aliases;
  - short names: exact only;
  - display repair of unknown names: "ТаКсИ сЕрвис" → "Такси сервис"; "ЖКХ и ТВ ПлюС" keeps ЖКХ/ТВ; "КАфЕ И Бар" → "Кафе и бар";
  - unknown names without case noise stay exactly as recognised: "Туту Отели" and the all-caps "ЗОЛОТОЕ ЯБЛОКО" (assert both are UNKNOWN first);
  - "ВСЕ ДЛЯ ДОМА" is an EXACT match of the alias "Всё для дома": category home_goods, displayName "Товары для дома", recognizedName "ВСЕ ДЛЯ ДОМА".
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 3.

### Task 3: Parser classification hardening (generic words, limits, conditions, two-letter names)

**Files:**
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/LineClassifier.kt`
- Create: `core/fixtures/synthetic/generic-word-percent.json`, `limits-in-name.json`, `condition-in-name.json`, `two-letter-names.json`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/LineClassifierTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/fixtures/SyntheticFixturesTest.kt` (case list)
- [ ] `GENERIC_WORDS` constant, exactly the ticket's 15 words, matched by `categoryKey` word, never fuzzily. In `classify` with a percentage: when every key word of the name text is generic, the segment is a `BarePercent`.
- [ ] Monetary-limit fragment, a named regex/matcher:
  - keyword: `до` | `макс.` | `максимум` | `не более`;
  - amount: an integer with optional single grouping spaces (`\d{1,3}( \d{3})+|\d+`);
  - currency: `₽` | `руб.` | `руб` (not followed by a letter) | `р.`;
  - optional suffix: `в месяц` | `в мес.` | `/мес`.
  - It is removed anywhere in a name (Entry name and NameCandidate). A standalone line that is only such a fragment is `Noise`.
- [ ] Condition suffix: from a whole-word `только по` or `кроме` to the end of a name, removed from Entry names and NameCandidates (a line starting with it is already noise). Strip limits and conditions after percentage removal, then re-apply the letter-count and generic-word checks: "5% до 3000 ₽" becomes a bare percentage.
- [ ] Two-letter standalone text is a `NameCandidate` when its key is a dictionary alias (`CategoryDictionary.isAliasKey`), otherwise `Noise`. `MIN_CANDIDATE_LETTERS` stays 3 for everything else.
- [ ] Unit tests for every limit form:
  - "до 3000 ₽", "до 1 000 ₽ в месяц", "макс. 3000 руб", "не более 5 000 р. в мес.", "максимум 500 руб.", "до 3000 ₽/мес";
  - each as a suffix, in the middle and standalone.
- [ ] Negative examples: "Товары до дома 5%" keeps its name; "Такси до 5%" is upTo; "до 3000" without currency stays in the name; "100 рублей" is not a limit.
- [ ] Condition tests: "Такси 5% только по кредитной карте" → "Такси"; "Все покупки кроме АЗС 1%" → "Все покупки".
- [ ] Generic-word tests: "Кэшбэк 5%", "Кешбэк 5%", "Cashback 5%", "Возврат 5%", "Бонусами на 5%" → bare; "Кэшбэк на такси 5%" stays an entry; a fuzzy near-miss "Кэшбак 5%" is not generic.
- [ ] Two-letter tests: "ЖД", "ТВ", "Ж/Д" are candidates; "ЖК", "Ок" are noise.
- [ ] Synthetic fixtures:
  - "Такси" + "Кэшбэк 5%" on one row → "Такси = 5";
  - "Такси 5% до 3000 ₽" → "Такси = 5", plus a standalone limit caption that is dropped;
  - "Такси 5% только по кредитной карте" → "Такси = 5";
  - "ЖД" + "3%" → "ЖД = 3".
- [ ] Confirm all stage 1 fixtures and tests still pass unchanged.
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 4.

### Task 4: Names wrapped onto two or three lines

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/NameContinuation.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/LineClassifier.kt` (`Entry.nameRect`, `endsWithHyphen` on `Entry` and `NameCandidate`)
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackParser.kt` (wire the step in, update the pipeline KDoc)
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/NameContinuationTest.kt`
- Create: `core/fixtures/synthetic/wrap-stacked-tile.json`, `wrap-one-line-entry.json`, `wrap-percent-on-continuation.json`, `wrap-hyphen.json`, `wrap-hyphen-percent-after-name.json`, `wrap-three-lines.json`, `wrap-caption-not-merged.json`, `wrap-boundary-join.json`, `wrap-boundary-split.json`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/fixtures/SyntheticFixturesTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/LineClassifierTest.kt` (the hyphen flag)
- [ ] Add `nameRect` to `SegmentKind.Entry`: the proportional slice of the segment box covering the name part (the side of the percentage holding the name).
- [ ] Add `endsWithHyphen` to `SegmentKind.Entry` and `SegmentKind.NameCandidate`, computed in `classify` from the name slice before separator trimming (a hyphen right after a letter at the end of the name part). Named constant for the accepted hyphen characters. Unit tests: "Развле-", "5% Развле-" and "Развле- 5%" set it; "Кафе -" (hyphen after a space), "Развле" and "Развле 5%" do not; the extracted names are unchanged from stage 1.
- [ ] Implement `NameContinuation.merge(segments, regionOf)`. A fragment is a `NameCandidate` or an `Entry`. Two fragments join when all of these hold:
  - the lower one is below the upper one;
  - height ratio ≤ `MAX_CONTINUATION_HEIGHT_RATIO = 1.25`;
  - the vertical gap is in `[0, MAX_CONTINUATION_GAP_SHARE × larger height]`, with the share = 0.5;
  - the left edges or the horizontal centres differ by ≤ `MAX_CONTINUATION_ALIGN_SHARE × larger height` (0.5). For an Entry fragment this is checked against its box and also its `nameRect`;
  - the brightness difference is ≤ `MAX_CONTINUATION_BRIGHTNESS_DIFF = 0.10` when both have brightness;
  - both are in the same region, which must be ≥ 0;
  - at most one percentage-bearing fragment per chain, and at most `MAX_CONTINUATION_LINES = 3` lines.
- [ ] Merge as in Architecture decisions: join the extracted name fragments, apply the hyphen rule at each fragment boundary, carry percent and upTo from the percentage-bearing fragment, build the merged kind directly. Return the merged segment list and the merged `regionOf`, which `LinePairing.pair` then uses.
- [ ] Unit tests on `pxPage` layouts:
  - every condition at its exact boundary and just past it: ratio 1.25 vs 1.3; gap 0.5 h vs 0.55 h; overlap (negative gap); left offset 0.5 h vs 0.55 h; centred alignment; brightness 0.10 vs 0.15 (use values exact in binary or compare with an epsilon in the rule); one brightness null;
  - different regions;
  - two percentage-bearing lines;
  - a fourth line not chained;
  - a noise, limit or condition caption not merged;
  - hyphen joins: "Развле-" / "чения" / "5%" (stacked candidates), "5% Развле-" / "чения" and "Развле- 5%" / "чения" all give "Развлечения = 5"; "Кафе -" / "бар" joins with a space.
- [ ] Synthetic fixtures with the ticket's required results:
  - stacked tile "Связь, интернет" / "и телевидение" / "5%" next to "Аптеки" / "3%" → "Связь, интернет и телевидение = 5", "Аптеки = 3";
  - "5% Связь, интернет" / "и телевидение" → "Связь, интернет и телевидение = 5";
  - "Связь, интернет" / "и ТВ 5%" → "Связь, интернет и ТВ = 5";
  - "5% Развле-" / "чения" → "Развлечения = 5";
  - "Развле- 5%" / "чения" → "Развлечения = 5" (percentage after the name);
  - a three-line chain;
  - a caption under a name that is not merged;
  - one positive and one negative boundary fixture.
- [ ] Confirm `rows-selectable` (caption "Только по кредитной карте") and all stage 1 fixtures keep their expected results.
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 5.

### Task 5: Multi-page parsing with selection across the import

**Files:**
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackParser.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackEntry.kt` (make it internal)
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/CashbackParserTest.kt`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/SelectionClassifierTest.kt`
- [ ] Make `CashbackParser` and `CashbackEntry` internal.
- [ ] Add `parsePages(pages: List<OcrPage>): List<CashbackEntry>`:
  - per page: classify, continuation, entries, reading order;
  - concatenate in page order;
  - one `SelectionClassifier.selected` call over all entries;
  - no dedupe.
- [ ] `parse(page)` = `parsePages(listOf(page)).distinctBy { key to percent }`.
- [ ] Keep `mergeImports` and its existing `CashbackParserTest` methods unchanged in this task. They are removed and migrated in task 6.
- [ ] Tests:
  - a two-page import where page 2 holds only dimmed rows: page 2 entries are not selected; each page parsed alone is all selected (the stage 1 behaviour, documented as the wrong result);
  - a single page through `parsePages` equals `parse` before dedupe;
  - empty page list → empty.
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 6.

### Task 6: Import entry point and import fixtures

**Files:**
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/importing/CashbackImport.kt`
- Create: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/importing/ImportedEntry.kt`
- Modify: `core/src/commonMain/kotlin/ws/karmanov/mycashback/core/parser/CashbackParser.kt` (remove `mergeImports`)
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/CashbackParserTest.kt` (remove the `mergeImports` tests)
- Create: `core/fixtures/imports/dimmed-second-page.json`, `misspelled-base-rate.json`
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/fixtures/FixtureModel.kt` (import fixture DTOs, `Fixtures.imports()`)
- Modify: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/parser/fixtures/FixtureFormatTest.kt` (the `imports/` branch)
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/importing/CashbackImportTest.kt`
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/importing/ImportFixturesTest.kt`
- [ ] `ImportedEntry` carries the fields listed in Architecture decisions.
- [ ] `CashbackImport.entries(pages)`: `parsePages`, then normalise, then compute `baseRate`, then dedupe by identity (first wins with all its fields), keeping reading order and page order. It never throws.
- [ ] Remove `mergeImports` from `CashbackParser` and delete its `CashbackParserTest` methods in this task, porting each case to `CashbackImportTest`: first wins with its flags (upTo), order kept across pages, the same name with different percents kept, empty input and empty pages → empty.
- [ ] Import fixture format, `imports/<case>.json`:
  - `description`;
  - `pages`: input objects with no `entries`;
  - `entries`: categoryId or null, displayName, recognizedName, percent, upTo, selected, baseRate, match.
  - `FixtureFormatTest` checks that it parses and that every page box is valid.
- [ ] Fixtures:
  - two pages, the second holding only dimmed rows, which are not selected;
  - "Все покупкки 1%" plus other entries → `base_rate`, TOLERANT, baseRate = true, displayName "Всё остальное".
- [ ] Unit tests:
  - no pages; pages with no categories; a zero-size page → empty;
  - the same known category with different percents → both entries in screen order;
  - the same category under two spellings with the same percent → one entry, the first wins;
  - two unknown entries with different keys and the same percent → both kept;
  - the same unknown key twice → collapses;
  - an unknown entry is never baseRate;
  - known entries show the dictionary display name, and recognizedName is kept;
  - match kinds are reported;
  - the ported `mergeImports` cases.
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 7.

### Task 7: Real fixtures through the import pipeline

**Files:**
- Create: `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/importing/RealImportTest.kt`
- [ ] For each engine, assert the exact `(categoryId, percent, selected, baseRate, match)` list and the display names:
  - `rows-dark`: telecom 5, pharmacies 3, restaurants 4, medicine 2, clothes 3.
  - `tiles-2col`: taxi 5, restaurants 5, medicine 5, clothes 5.
  - `rows-selectable`:
    - base_rate 1 (selected) and base_rate 2 (not selected);
    - air_tickets 5, art 25 (not selected), medicine 5, clothes 5, hotels 5;
    - "Туту Отели" 20, unknown with key "туту отели", not selected;
    - photo_video 5 (not selected) and jewelry 5 (not selected).
- [ ] Import `rows-dark` + `tiles-2col` as one import: restaurants appears twice (4 and 5), medicine twice (2 and 5), clothes twice (3 and 5), all selected, in page order.
- [ ] Assert that PaddleOCR case noise ("КАфЕ И РЕСТОРАНЫ", "ОтелИ", "ТаКсИ") resolves to the same categories, and that recognizedName keeps the engine text.
- [ ] Confirm the stage 1 `RealFixturesTest` (parser level) still passes unchanged.
- [ ] Run `./gradlew :core:allTests :shared:allTests`. It must pass before task 8.

### Task 8: Verify acceptance criteria

- [ ] Run `./gradlew :core:allTests :shared:allTests` (JVM and iOS simulator).
- [ ] Run `./gradlew :androidApp:assembleDebug` and the README `xcodebuild` iOS simulator build.
- [ ] Run `./gradlew :core:dependencies --configuration jvmRuntimeClasspath`: only the Kotlin stdlib and kotlinx-datetime. `core/build.gradle.kts` dependencies are unchanged.
- [ ] Check the parser-hardening cases against stage 1. In a temporary worktree of `master`, outside the repository tree, copy in the new parser-level synthetic fixtures and add a throwaway commonTest that runs each case through stage 1 code (`CashbackParser.parse`, `mergeImports` of per-page `parse`, or the internal `LineClassifier.classify`) and prints the result. Remove the worktree afterwards.
- [ ] Positive regression cases: each one is a "Required" result of the ticket's parser-hardening section, and its stage 1 result must differ from the required one:
  - R1 `wrap-stacked-tile`: "Связь, интернет и телевидение = 5", "Аптеки = 3";
  - R2 `wrap-one-line-entry`: "Связь, интернет и телевидение = 5";
  - R3 `wrap-percent-on-continuation`: "Связь, интернет и ТВ = 5";
  - R4 `wrap-hyphen` and `wrap-hyphen-percent-after-name`: "Развлечения = 5";
  - R5 `wrap-three-lines` and `wrap-boundary-join`: the joined name;
  - R6 `generic-word-percent`: "Такси = 5";
  - R7 `limits-in-name`: "Такси = 5";
  - R8 a standalone monetary-limit line ("до 1 000 ₽ в месяц") is `Noise` (stage 1: `NameCandidate`);
  - R9 `condition-in-name`: "Такси = 5";
  - R10 the two-page import with a dimmed second page: page 2 entries not selected (stage 1 via `mergeImports`: selected);
  - R11 `two-letter-names`: "ЖД = 3".
- [ ] Negative controls and preserved behaviour must give their expected result on both stage 1 and the new code:
  - `wrap-caption-not-merged` and `wrap-boundary-split`;
  - `rows-selectable` and every stage 1 fixture;
  - "Товары до дома 5%" keeps its name; "Такси до 5%" is upTo; "до 3000" without currency stays in the name;
  - "Кэшбак 5%" and "Кэшбэк на такси 5%" stay entries;
  - "ЖК" and "Ок" are noise;
  - a single page keeps its stage 1 selection.
- [ ] No coverage tool exists and none may be added. Instead, review that every new rule, constant and public function has a direct test.

### Task 9: Update documentation

- [ ] Create `docs/categories.md`:
  - the dictionary structure, versioning and the never-change rule for identifiers;
  - how to add a category or an alias, and the conservative-merge policy with the required examples;
  - the validation tests;
  - the normaliser rules: exact, tolerant thresholds, ties, display repair.
- [ ] Create `docs/import.md`: `CashbackImport.entries`, the `ImportedEntry` fields, selection across pages, dedupe identity, order, never throws.
- [ ] Update `docs/parser-input.md`:
  - brightness grouping over the whole import;
  - the import fixture format under `imports/`;
  - a summary of the continuation (including the hyphen rule), generic-word and limit/condition rules, with pointers to the KDoc.
- [ ] Update `README.md`: the module table (`core.category`, `core.importing`, `core/fixtures/imports/`), the tests section and links to the new docs.

## Appendix: canonical categories (id: display name; notable aliases)

- base_rate: Всё остальное; Все покупки, На всё, На все покупки, Остальные покупки, Все остальные покупки, Прочие покупки, Любые покупки
- supermarkets: Супермаркеты; Продукты, Продуктовые магазины, Продуктовые супермаркеты, Продукты питания
- restaurants: Кафе и рестораны; Рестораны, Рестораны и кафе, Кафе, Кафе, бары, рестораны
- fast_food: Фастфуд; Фаст-фуд, Фаст фуд
- coffee_shops: Кофейни
- food_delivery: Доставка еды
- pharmacies: Аптеки; Аптека
- medicine: Медицина; Медицинские услуги, Медицинские клиники, Здоровье и медицина, Медицина и здоровье, Медицинские центры, Клиники
- dentistry: Стоматология
- optics: Оптика
- clothes: Одежда и обувь; Магазины одежды, Одежда
- shoes: Обувь
- accessories: Аксессуары
- jewelry: Ювелирные изделия; Ювелирные украшения, Ювелирные магазины
- cosmetics: Косметика и парфюмерия; Косметика, Парфюмерия
- beauty: Салоны красоты; Красота, Парикмахерские
- telecom: Связь, интернет и ТВ; Связь, Мобильная связь, Сотовая связь, Интернет и ТВ, Связь и интернет, Связь, интернет и телевидение, Интернет и телевидение, ТВ
- utilities: ЖКХ; ЖКУ, Коммунальные услуги, Коммунальные платежи
- fuel: АЗС; Топливо, Заправки, Автозаправки, Топливо и АЗС, АЗС и топливо
- car_services: Автоуслуги; Автосервис, Автосервисы
- car_parts: Автозапчасти; Запчасти, Автозапчасти и автотовары
- car_wash: Автомойки; Автомойка
- parking: Парковки; Парковка
- toll_roads: Платные дороги
- car_rental: Аренда авто; Аренда автомобилей, Прокат автомобилей
- carsharing: Каршеринг
- kicksharing: Самокаты; Кикшеринг, Аренда самокатов, Электросамокаты
- taxi: Такси
- public_transport: Общественный транспорт; Городской транспорт, Метро
- air_tickets: Авиабилеты; Авиакомпании
- railway_tickets: Ж/д билеты; ЖД билеты, Железнодорожные билеты, ЖД, Ж/Д
- bus_tickets: Автобусные билеты; Междугородние автобусы
- hotels: Отели; Гостиницы, Отели и гостиницы
- travel: Путешествия; Туризм
- tour_agencies: Турагентства; Туроператоры, Турагентства и туроператоры
- duty_free: Duty Free; Дьюти фри
- cinema: Кино; Кинотеатры
- online_cinema: Онлайн-кинотеатры
- entertainment: Развлечения; Развлечения и досуг
- theatres: Театры; Театр
- concerts: Концерты
- museums: Музеи; Музеи и выставки
- art: Искусство
- books: Книги; Книжные магазины
- stationery: Канцтовары; Канцелярия, Канцелярские товары
- music: Музыка
- games: Игры; Видеоигры, Компьютерные игры
- digital_goods: Цифровые товары
- sport_goods: Спорттовары; Спортивные товары, Товары для спорта
- fitness: Фитнес; Фитнес-клубы
- electronics: Электроника; Цифровая техника, Электроника и техника
- home_appliances: Бытовая техника
- home_repair: Дом и ремонт; Строительство и ремонт, Товары для ремонта, Стройматериалы
- home_goods: Товары для дома; Всё для дома
- furniture: Мебель
- garden: Дача и сад; Сад и огород, Товары для сада
- pets: Животные; Зоотовары, Товары для животных, Зоомагазины
- veterinary: Ветеринария; Ветклиники, Ветеринарные клиники
- kids: Детские товары; Товары для детей, Для детей
- toys: Игрушки
- flowers: Цветы
- souvenirs: Сувениры; Подарки и сувениры, Сувениры и подарки
- education: Образование; Обучение, Образовательные услуги
- marketplaces: Маркетплейсы
- household_chemicals: Бытовая химия
- photo_video: Фото и видео
- hobby: Хобби; Хобби и творчество, Товары для хобби
- dry_cleaning: Химчистка; Химчистки
- charity: Благотворительность

The implementer may add further alias spellings used by the listed banks. Any addition must keep the required merges and non-merges, and the validation tests, green.

## Post-Completion

- Manual: open the Android and iOS apps once to confirm the placeholder screen still launches; nothing user-facing changed.
