package ws.karmanov.mycashback.data

import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.CategoryNormalizer
import ws.karmanov.mycashback.core.category.MatchKind

/** What a typed category name stands for, as [CategoryCatalog.resolve] decides it. */
sealed class CategoryResolution {
    /** The text names the dictionary [category]; [match] is [MatchKind.EXACT] or [MatchKind.TOLERANT]. */
    data class Known(val category: Category, val match: MatchKind) : CategoryResolution()

    /**
     * The text names no dictionary category; it is stored as the user's own category with
     * [displayName], and rules with the same [key] are the same category.
     */
    data class New(val displayName: String, val key: String) : CategoryResolution()

    /** Nothing comparable is left in the text (blank, or only punctuation). */
    data object Empty : CategoryResolution()
}

/**
 * Category search and resolution shared by the category picker and the store, so that what the
 * picker shows for typed text is exactly what a save stores.
 */
object CategoryCatalog {

    /** Every category with the folded strings a query is looked for in, in [search] order. */
    private val indexed: List<Pair<Category, List<String>>> by lazy {
        CategoryDictionary.categories
            .sortedWith(CATEGORY_ORDER)
            .map { category -> category to (listOf(category.displayName) + category.aliases).map(::searchFold).distinct() }
    }

    /**
     * The dictionary categories whose display name or an alias contains [query], both compared in
     * their [searchFold] form: the base rate first, then by display name in Russian order. A blank
     * query returns every category.
     */
    fun search(query: String): List<Category> {
        val folded = searchFold(query)
        return indexed
            .filter { (_, searchable) -> folded.isEmpty() || searchable.any { folded in it } }
            .map { it.first }
    }

    /**
     * Resolves typed [text]: whitespace runs are collapsed to one space and the result goes through
     * [CategoryNormalizer.normalize]. A dictionary match gives [CategoryResolution.Known]; otherwise
     * a non-blank key and display name give [CategoryResolution.New], and anything else
     * [CategoryResolution.Empty].
     */
    fun resolve(text: String): CategoryResolution {
        val normalized = CategoryNormalizer.normalize(collapseWhitespace(text))
        val category = normalized.category
        return when {
            category != null -> CategoryResolution.Known(category, normalized.match)
            normalized.key.isBlank() || normalized.displayName.isBlank() -> CategoryResolution.Empty
            else -> CategoryResolution.New(normalized.displayName, normalized.key)
        }
    }
}

/** The base rate first, then by display name in Russian order, then by id for stability. */
private val CATEGORY_ORDER: Comparator<Category> =
    compareByDescending<Category> { it.id == CategoryDictionary.BASE_RATE_ID }
        .thenBy(RussianOrder) { it.displayName }
        .thenBy { it.id }
