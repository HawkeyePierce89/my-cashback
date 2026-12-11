# Import pipeline

An import is one or more screenshots of the same bank screen, for example a long category list captured in two scrolls. `:core` turns the OCR pages of one import into the final list for the confirmation screen through one public entry point, in `ws.karmanov.mycashback.core.importing`:

```kotlin
CashbackImport.entries(pages: List<OcrPage>): List<ImportedEntry>
```

Each `OcrPage` is one OCR pass over one screenshot, as defined in [Parser input](parser-input.md). Pass the pages in the order the user took the screenshots.

`ImportedEntry` is not what the store saves. The confirmation screen (see [App screens](ui.md#import-confirmation)) starts each row from an entry and lets the user check, edit, remove and add rows. Each checked row then becomes a `ConfirmedEntry(category, recognizedName, percent, upTo)`, and `CashbackStore.saveImport` saves those rows as the bank's rules for the import month. The rule's identity and display name come from the confirmed `category` (`Known(categoryId)` for a known entry, `FreeText(displayName)` otherwise, or whatever the user edited it to). `recognizedName` is kept as provenance only. The store saves every entry it is given, so the screen passes only the checked rows. See [Saving an import](storage.md#saving-an-import).

## ImportedEntry

```kotlin
ImportedEntry(
    categoryId: String?,
    displayName: String,
    recognizedName: String,
    key: String,
    percent: Percent,
    upTo: Boolean,
    selected: Boolean,
    baseRate: Boolean,
    match: MatchKind,
)
```

| Field | Meaning |
|---|---|
| `categoryId` | The id of the canonical category in `CategoryDictionary`, or `null` when the name matched none. |
| `displayName` | The name to show: the dictionary display name for a known category, or for an unknown one the recognised name with Latin look-alikes inside Cyrillic words made Cyrillic and its case noise repaired (see [Category dictionary](categories.md#unknown-and-display-repair)). |
| `recognizedName` | The name exactly as the parser read it from the screenshot: the OCR text after limits, conditions and percentages are removed and wrapped lines are joined. |
| `key` | The `categoryKey` of `recognizedName`. |
| `percent` | The cashback rate, an exact decimal in `(0, 100]` (`percent.value` is the canonical string, such as `"1.5"`). `Percent` is `Comparable`: it compares exact decimal values without floating point, so `1.5 < 10` and `1.50 == 1.5`. |
| `upTo` | Whether the rate was written as "до N%" (up to N%). |
| `selected` | Whether the category is selected (shown normally) rather than dimmed, decided over every page of the import. |
| `baseRate` | Whether this is the base rate for all other purchases: `categoryId == CategoryDictionary.BASE_RATE_ID`. An unknown entry is never the base rate. |
| `match` | How the name was mapped: `EXACT`, `TOLERANT` (within a few OCR errors) or `UNKNOWN`. `categoryId` is `null` exactly when `match` is `UNKNOWN`. |

## Pipeline

1. **Parse every page** (`CashbackParser.parsePages`): each page is classified, wrapped names are joined, names are paired with percentages, and the entries are put in reading order. The pages are then concatenated in the given order. Nothing is deduplicated at this step.
2. **Decide selection across the import.** Brightness grouping (see [Parser input](parser-input.md#brightness)) runs once over the entries of all pages together, not page by page. A screenshot that holds only dimmed rows is therefore reported as not selected, because the selected rows of another screenshot form the bright group. Parsed alone, such a page would have one group and every row would look selected.
3. **Normalise** each recognised name with `CategoryNormalizer.normalize` (see [Category dictionary](categories.md#normaliser)). That gives `categoryId`, `displayName` and `match`. `baseRate` is then set from the resolved category, so a misread base-rate line such as "Все покупкки" still becomes `base_rate` ("Всё остальное") through the tolerant match.
4. **Remove duplicates.** The identity of an entry is:
   - `(categoryId, percent)` for a known category;
   - `("?" + key, percent)` for an unknown name.

   The first entry with a given identity wins with all its fields (display and recognised name, `upTo`, `selected`, `match`). Later duplicates are dropped. The effects are:
   - the same category under two spellings with the same percent ("Рестораны 5%" on one page, "Кафе и рестораны 5%" on another) is one entry;
   - the same category with different percents stays as separate entries;
   - two different unknown names with the same percent are both kept, while the same unknown key twice collapses to one;
   - an overlap between two scrolled screenshots does not produce duplicates.

## Order

Entries keep reading order within a page and page order across pages, and deduplication only removes entries. The list is therefore in the order the user saw the categories.

## Errors

`entries` never throws. An empty page list, pages with no categories or an invalid page (for example a zero-size image) give an empty list. Odd lines are dropped by the parser's sanitisation (see [Parser input](parser-input.md#sanitisation)), and the rest of the page still yields a partial result.

## Tests

- `core/src/commonTest/kotlin/ws/karmanov/mycashback/core/importing/CashbackImportTest.kt` covers the rules above.
- `ImportFixturesTest.kt` runs every `core/fixtures/imports/*.json` fixture (format in [Parser input](parser-input.md#import-fixtures)).
- `RealImportTest.kt` runs the real screenshots of both OCR engines through the pipeline and compares the entries in full with `real/<shot>.import.json` (see [Parser input](parser-input.md#real-import-expectations)), separately and as one combined import. The on-device OCR tests use the same files.
