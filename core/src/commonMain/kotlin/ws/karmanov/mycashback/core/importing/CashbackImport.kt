package ws.karmanov.mycashback.core.importing

import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.CategoryNormalizer
import ws.karmanov.mycashback.core.parser.CashbackParser
import ws.karmanov.mycashback.core.parser.OcrPage

/**
 * Turns the OCR pages of one import (several screenshots of the same bank screen) into the final
 * list of cashback categories for the confirmation screen.
 *
 * The pipeline, in order:
 * 1. parse every page and decide selection once over all of them (see [CashbackParser.parsePages]);
 * 2. map each recognised name to a canonical category or mark it unknown (see [CategoryNormalizer]);
 *    an entry is the base rate when its category is [CategoryDictionary.BASE_RATE_ID];
 * 3. remove duplicates: identity is `(categoryId, percent)` for a known category and
 *    `("?" + key, percent)` for an unknown name. The first entry wins with all its fields.
 *
 * The result keeps reading order within a page and page order across pages. Nothing throws: odd
 * input yields an empty list or a partial result.
 */
object CashbackImport {

    /** Prefix of the identity of an unknown name, so it never equals a category id. */
    private const val UNKNOWN_IDENTITY_PREFIX = "?"

    /** The cashback categories of the import made of [pages], in page and reading order, without duplicates. */
    fun entries(pages: List<OcrPage>): List<ImportedEntry> =
        CashbackParser.parsePages(pages)
            .map { entry ->
                val normalized = CategoryNormalizer.normalize(entry.name)
                val categoryId = normalized.category?.id
                ImportedEntry(
                    categoryId = categoryId,
                    displayName = normalized.displayName,
                    recognizedName = entry.name,
                    key = entry.key,
                    percent = entry.percent,
                    upTo = entry.upTo,
                    selected = entry.selected,
                    baseRate = categoryId == CategoryDictionary.BASE_RATE_ID,
                    match = normalized.match,
                )
            }
            .distinctBy { (it.categoryId ?: (UNKNOWN_IDENTITY_PREFIX + it.key)) to it.percent }
}
