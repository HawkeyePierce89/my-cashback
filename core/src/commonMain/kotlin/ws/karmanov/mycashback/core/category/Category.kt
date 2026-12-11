package ws.karmanov.mycashback.core.category

/**
 * A canonical cashback category.
 *
 * [id] is a stable slug (`^[a-z][a-z0-9]*(_[a-z0-9]+)*$`), [displayName] is the name shown to the
 * user, and [aliases] are the spellings banks use for it. The display name is always one of the
 * aliases. Aliases are compared by their [ws.karmanov.mycashback.core.parser.categoryKey].
 */
data class Category(
    val id: String,
    val displayName: String,
    val aliases: List<String>,
)
