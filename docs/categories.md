# Category dictionary and normaliser

Banks name the same cashback category in different ways: "Рестораны", "Кафе" and "Кафе и рестораны" all mean one thing. `:core` therefore ships a built-in dictionary of canonical categories (`ws.karmanov.mycashback.core.category`). The normaliser maps each recognised name to one of those categories, or marks it unknown. This document describes the dictionary data, the rules for changing it, the tests that guard it, and the normaliser.

## Structure

```kotlin
Category(id: String, displayName: String, aliases: List<String>)

object CategoryDictionary {
    const val VERSION: Int
    const val BASE_RATE_ID: String = "base_rate"
    val categories: List<Category>
    fun byId(id: String): Category?
}
```

- The data is a plain Kotlin list in `CategoryData.kt`, written with the helper `category(id, displayName, vararg aliases)`. The helper puts the display name first among the aliases, so the display name is always an alias too.
- `id` is a stable slug matching `^[a-z][a-z0-9]*(_[a-z0-9]+)*$` (`supermarkets`, `car_wash`).
- `displayName` is the name shown to the user for a known category.
- `aliases` are the spellings banks use. Aliases are compared by their `categoryKey`: the text is lower-cased, Latin look-alike letters inside Cyrillic words become Cyrillic (see [Latin look-alike folding](#latin-look-alike-folding)), `ё` becomes `е`, every character that is not a letter or a digit becomes a space, and whitespace runs are collapsed. So "ВСЕ ДЛЯ ДОМА", "Всё для дома" and "Все для дома" are the same alias, and so are "Ж/Д" and "Ж Д". "Такcи" with a Latin `c` has the key "такси".
- The alias index (`categoryKey` → `Category`) and the id index are built lazily on first use.
- `categories` keeps a stable order: the order in `CategoryData.kt`.
- `base_rate` (display name "Всё остальное") is the special base-rate category: the rate for every purchase outside the chosen categories. Its aliases are the base-rate spellings ("Все покупки", "На всё", "Остальные покупки", ...). The parser's own base-rate flag reads the same alias keys (`CategoryDictionary.baseRateKeys`), so the data has a single source.

The `category/` source files:

| File | Contents |
|---|---|
| `Category.kt` | `Category`. |
| `CategoryData.kt` | `CATEGORY_DATA`, the dictionary data. |
| `CategoryDictionary.kt` | `CategoryDictionary`: the indexes, `byId`, and the internal `byAliasKey`, `isAliasKey` and `baseRateKeys`. |
| `CategoryNormalizer.kt` | `CategoryNormalizer`, `MatchKind`, `NormalizedName`. |

## Versioning

`CategoryDictionary.VERSION` is the version of the data. It started at 1 and is 2 since stage 3, which added the dictionary gaps listed under [Conservative merges](#conservative-merges). Bump it in the same commit as any change to `CATEGORY_DATA`: a new category, a new or removed alias, or a changed display name. The store does not record the dictionary version yet (schema 1); a later schema can add it to re-normalise stored rules when the dictionary changes.

**Identifiers never change.** Once released, an id is stored by users' devices. Never rename an id, never reuse one for another meaning, and never delete one. To retire a category, keep its id and move nothing into it. A display name may be reworded, because it is only shown, never stored as an identity.

## Changing the data

### Adding an alias

1. Add the spelling to the category's `aliases` in `CategoryData.kt`. Write it as banks show it; the key takes care of case, `ё` and punctuation.
2. Make sure its key belongs to no other category. The validation tests fail on a key shared by two categories.
3. Bump `VERSION`.

### Adding a category

1. Pick a new slug id; it is permanent (see above).
2. Add `category("<id>", "<display name>", "<alias>", ...)` to `CATEGORY_DATA`, next to related categories.
3. Bump `VERSION`.
4. If the category merges or separates names that a bank could confuse, add a test for that next to the existing merge tests in `CategoryDictionaryTest`.

### What the parser reads from the data

The parser reads the dictionary too, so a data change can change parser output:

- Adding or removing a `base_rate` alias changes which names the parser flags as the base rate. Update the expected key sets in `CategoryDictionaryTest.baseRateKeysAreTheStageOneSpellings` and `BaseRateTest.everyDocumentedKeyIsABaseRate` in the same commit.
- An alias whose key has two letters ("ЖД", "ТВ") makes that two-letter text a name candidate instead of noise (see [Parser input](parser-input.md#how-names-are-read)).
- When a wrapped name breaks at a hyphen, the parser keeps the hyphen only when the hyphenated spelling is a known category, so a hyphenated alias ("Онлайн-кинотеатры") also decides how such a wrap is joined.

Run the synthetic and real fixtures after any of these changes.

### Conservative merges

Merge two spellings into one category only when banks use them for the same thing. When in doubt, keep them separate: an unknown or separate category costs the user one tap on the confirmation screen, but a wrong merge silently attributes cashback to the wrong category.

Required merges, each tested:

- restaurants: "Кафе и рестораны", "Рестораны", "Рестораны и кафе", "Кафе";
- clothes: "Одежда и обувь", "Магазины одежды", "Одежда";
- medicine: "Медицина", "Медицинские услуги", "Медицинские клиники", "Здоровье и медицина", "Здоровье";
- telecom: "Связь, интернет и ТВ", "Связь", "Мобильная связь", "Интернет и ТВ", "Связь, интернет и телевидение", "ТВ";
- supermarkets: "Супермаркеты", "Продукты", "Продуктовые магазины";
- fuel: "АЗС", "Топливо", "Заправки";
- railway_tickets: "Ж/д билеты", "ЖД", "Ж/д", "Ж/Д", "ЖД билеты";
- sport_goods: "Спорттовары", "Спорт";
- kids: "Детские товары", "Дети";
- public_transport: "Общественный транспорт", "Транспорт";
- auto: "Авто", "Автомобиль";
- beauty: "Салоны красоты", "Парикмахерские".

Required separations, each tested:

- fast food (`fast_food`) is not restaurants; pharmacies (`pharmacies`) are not medicine;
- car services (`car_services`) and car parts (`car_parts`) are separate; hotels (`hotels`), air tickets (`air_tickets`), railway tickets (`railway_tickets`) and taxi (`taxi`) are each their own category;
- "Авто" (`auto`) is its own category, apart from fuel (`fuel`), car services and car parts;
- "Электроника и бытовая техника" (`electronics_appliances`) is its own category, apart from electronics (`electronics`) and home appliances (`home_appliances`);
- "Красота" (`beauty_general`) is its own category, apart from beauty salons and hairdressers (`beauty`).

Combined names that span two categories are not aliases and stay unknown, each tested: "Красота и здоровье" and "Аптеки и оптика". Mapping them to either half would attribute the cashback to the wrong category for the other half.

A bank's branded name is not an alias. "Туту Отели" is deliberately not listed: it stays unknown and keeps its own name, even though it sells hotels.

## Validation tests

`core/src/commonTest/kotlin/ws/karmanov/mycashback/core/category/CategoryDictionaryTest.kt` checks the data on every test run:

- there are at least 60 categories, and `VERSION` is positive;
- ids are unique and match the slug pattern;
- no alias is empty, either as written or as a key;
- no alias key belongs to two categories;
- every display name is an alias of its own category;
- every alias resolves to its own category through the index;
- `byId` finds every category and rejects an unknown id; alias lookup ignores case, `ё` and punctuation;
- every required merge and separation above, "Туту Отели" and the combined names not being listed, and the two-letter alias keys `жд` and `тв`;
- `VERSION` is 2;
- the base-rate keys are exactly the stage 1 spellings.

`CategoryNormalizerTest.kt` in the same directory covers the normaliser rules below, including each tolerance boundary.

## Normaliser

```kotlin
CategoryNormalizer.normalize(recognized: String): NormalizedName

NormalizedName(category: Category?, displayName: String, recognizedName: String, key: String, match: MatchKind)
enum class MatchKind { EXACT, TOLERANT, UNKNOWN }
```

`key` is `categoryKey(recognized)` and `recognizedName` is the input unchanged. The rules are tried in order, and the call never throws.

### Latin look-alike folding

OCR sometimes returns a Latin letter in place of the Cyrillic letter it looks like: "Такcи" with a Latin `c`. One internal table (`foldLookAlikes` in `CategoryKey.kt`) maps the twelve Latin letters a c e o p x y k m t h b to the Cyrillic а с е о р х у к м т н в. Upper case maps to upper case and lower case to lower case; lower-case `b` maps to `в`, so the lower-cased key stays case-insensitive.

- A word is a maximal run of letters and digits.
- A word is folded only when it contains at least one Cyrillic letter. All-Latin words ("Duty Free", "tutu") and words of digits and Latin letters only ("3x", "5K") are untouched, so in "Кафе tutu" only "Кафе" is folded.
- `categoryKey` folds on its lower-case path, so "Такcи" is an exact match of `taxi`.
- The display repair of unknown names applies the same fold, preserving case, before the case-noise repair (see below).

### Exact

The key equals the key of some alias. "ВСЕ ДЛЯ ДОМА" is an exact match of the alias "Всё для дома": category `home_goods`, display name "Товары для дома".

### Tolerant

The tolerant match allows for a few OCR errors in an otherwise known name.

1. Only aliases with the same number of words as the input are considered. Words are compared position by position, so a missing word or a reordered name never matches.
2. An alias's score is the sum of the per-position word edit distances (Levenshtein).
3. Each alias has an allowance that depends on L, the smaller letter count of the input and that alias:

   | L (letters) | Allowance | Constant |
   |---|---|---|
   | ≤ 5 | 0 (exact only) | `TOLERANCE_SHORT_MAX_LETTERS = 5`, `TOLERANCE_SHORT_ALLOWANCE` |
   | 6–11 | 1 | `TOLERANCE_MEDIUM_MAX_LETTERS = 11`, `TOLERANCE_MEDIUM_ALLOWANCE` |
   | ≥ 12 | 2 | `TOLERANCE_LONG_ALLOWANCE` |

   Short names get no allowance, because one wrong letter in a short word too often makes another real word.
4. A category's score is the smallest score among its aliases. The category is within allowance if any of its aliases with that score is within that alias's own allowance.
5. The match is accepted only when exactly one category has the smallest score overall and that category is within allowance. **A tie between two categories means unknown**, even if both are within allowance.

Examples: "ИсКкусство" → `art`, "Медицинскне клиники" → `medicine`, "Все покупкки" → `base_rate`, all with `TOLERANT`.

### Unknown and display repair

No category matched: `category` is null and `match` is `UNKNOWN`. The name becomes the user's own category, and `displayName` is the recognised name with its look-alikes folded and its case noise repaired:

- First, Latin look-alikes inside Cyrillic words become Cyrillic, keeping their case ("Сyпер бар" with a Latin `y` → "Супер бар"). This runs whether or not the name has case noise.
- Words are separated by whitespace, and only letters decide the casing.
- A word has case noise when it has an uppercase letter after its first letter but not all of its letters are uppercase ("ТаКсИ", "ПлюС").
- Without case noise anywhere, the name is shown exactly as recognised: "Туту Отели" and the all-caps "ЗОЛОТОЕ ЯБЛОКО" stay as they are.
- With case noise, every word is lower-cased except all-uppercase words of 2–4 letters, which are kept as abbreviations. Then the first letter of the whole name is capitalised. A single capital letter is not an abbreviation.

Examples: "ТаКсИ сЕрвис" → "Такси сервис"; "ЖКХ и ТВ ПлюС" → "ЖКХ и ТВ плюс"; "КАфЕ И Бар" → "Кафе и бар"; "СyПер бар" (Latin `y`) → "Супер бар".

A known category always shows its dictionary display name, so no repair is needed for it.
