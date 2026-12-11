package ws.karmanov.mycashback.data

/** [text] lower-cased with `ё` folded to `е`: the form Russian order and bank match keys compare. */
internal fun foldRussian(text: String): String = text.lowercase().replace('ё', 'е')

/**
 * Russian order of display strings: compares [foldRussian] forms by Unicode code point. "ёлка" sorts
 * as "елка", case is ignored, and digits come before Latin letters, which come before Cyrillic ones.
 * Strings with the same folded form compare equal, so a stable sort keeps their original order.
 */
internal val RussianOrder: Comparator<String> = Comparator { a, b -> compareCodePoints(foldRussian(a), foldRussian(b)) }

/**
 * Compares two strings by code point rather than by UTF-16 unit. The two orders differ only when a
 * surrogate meets a unit in U+E000..U+FFFF; shifting those ranges makes unit order match code-point
 * order without decoding pairs.
 */
private fun compareCodePoints(a: String, b: String): Int {
    val length = minOf(a.length, b.length)
    for (i in 0 until length) {
        val x = a[i]
        val y = b[i]
        if (x != y) return codePointRank(x) - codePointRank(y)
    }
    return a.length - b.length
}

private fun codePointRank(unit: Char): Int {
    val code = unit.code
    return when {
        code >= 0xE000 -> code - 0x800
        code >= 0xD800 -> code + 0x2000
        else -> code
    }
}
