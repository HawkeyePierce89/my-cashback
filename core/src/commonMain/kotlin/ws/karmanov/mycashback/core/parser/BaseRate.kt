package ws.karmanov.mycashback.core.parser

/**
 * Comparison keys (see [categoryKey]) of the base rate: the rate for all purchases outside the
 * chosen categories. "Все покупки", "ВСЕ поКупки" and "На всё" match; "Все для дома" does not.
 */
internal val BASE_RATE_KEYS: Set<String> = setOf(
    "все покупки",
    "на все",
    "на все покупки",
    "остальные покупки",
    "все остальное",
    "все остальные покупки",
    "прочие покупки",
    "любые покупки",
)

/** Whether the category with comparison key [key] is the base rate (parser step 8). */
internal fun isBaseRate(key: String): Boolean = key in BASE_RATE_KEYS
