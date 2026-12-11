package ws.karmanov.mycashback.core.category

import ws.karmanov.mycashback.core.parser.categoryKey

/**
 * The built-in dictionary of canonical cashback categories.
 *
 * Every alias is indexed by its [categoryKey], so "КАфе и РеСТОраНы" and "Кафе и рестораны" find the
 * same category. No alias key belongs to two categories.
 */
object CategoryDictionary {

    /** Version of the dictionary data. Bump it on any change to [categories] (ids, names or aliases). */
    const val VERSION: Int = 1

    /** Id of the base rate: the rate for all purchases outside the chosen categories. */
    const val BASE_RATE_ID: String = "base_rate"

    /** Every canonical category, in a stable order. */
    val categories: List<Category> = CATEGORY_DATA

    private val byIdIndex: Map<String, Category> by lazy { categories.associateBy { it.id } }

    private val aliasIndex: Map<String, Category> by lazy {
        buildMap {
            for (category in categories) {
                for (alias in category.aliases) put(categoryKey(alias), category)
            }
        }
    }

    /** The category with [id], or null when there is none. */
    fun byId(id: String): Category? = byIdIndex[id]

    /** The category one of whose aliases has comparison key [key], or null. */
    internal fun byAliasKey(key: String): Category? = aliasIndex[key]

    /** Whether [key] is the comparison key of some alias. */
    internal fun isAliasKey(key: String): Boolean = key in aliasIndex

    /** Comparison keys of every alias of the base rate ("все покупки", "на все", ...). */
    internal val baseRateKeys: Set<String> by lazy {
        byIdIndex.getValue(BASE_RATE_ID).aliases.mapTo(mutableSetOf()) { categoryKey(it) }
    }
}
