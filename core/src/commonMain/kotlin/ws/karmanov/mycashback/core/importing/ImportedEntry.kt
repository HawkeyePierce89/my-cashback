package ws.karmanov.mycashback.core.importing

import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.parser.Percent

/**
 * One cashback category of an import, as shown on the confirmation screen.
 *
 * @property categoryId the id of the canonical category in [CategoryDictionary], or null when the
 *   name matched none ([match] is [MatchKind.UNKNOWN]).
 * @property displayName the dictionary display name of a known category, or the recognised name
 *   with its case noise repaired for an unknown one.
 * @property recognizedName the name exactly as the parser read it from the screenshot.
 * @property key the comparison key of [recognizedName] (see [ws.karmanov.mycashback.core.parser.categoryKey]).
 * @property percent the cashback rate.
 * @property upTo whether the rate was written as "до N%" (up to N%).
 * @property selected whether the category is selected (not dimmed), decided over every page of the import.
 * @property baseRate whether this is the base rate: the category is [CategoryDictionary.BASE_RATE_ID].
 * @property match how [recognizedName] was mapped to the category.
 */
data class ImportedEntry(
    val categoryId: String?,
    val displayName: String,
    val recognizedName: String,
    val key: String,
    val percent: Percent,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
    val match: MatchKind,
)
