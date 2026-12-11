package ws.karmanov.mycashback.data

import kotlin.jvm.JvmInline

/**
 * What makes two rules of one bank and month the same category, as stored in
 * `cashback_rule.category_identity`.
 *
 * A known category is `"id:" + categoryId` and an unknown one is `"key:" + categoryKey`. The
 * prefixes make the two kinds impossible to confuse, even when an id and a key are spelled the same.
 */
@JvmInline
internal value class CategoryIdentity private constructor(val value: String) {
    internal companion object {
        private const val KNOWN_PREFIX = "id:"
        private const val UNKNOWN_PREFIX = "key:"

        /** The identity of the dictionary category [categoryId]. */
        fun known(categoryId: String): CategoryIdentity = CategoryIdentity(KNOWN_PREFIX + categoryId)

        /** The identity of an unknown category by its comparison key (see `categoryKey`). */
        fun unknown(categoryKey: String): CategoryIdentity = CategoryIdentity(UNKNOWN_PREFIX + categoryKey)
    }
}
