package ws.karmanov.mycashback.core.parser

/**
 * The comparison key of a category name: lowercase, Latin look-alikes inside Cyrillic words become
 * Cyrillic (see [foldLookAlikes]), `ё` becomes `е`, every character that is not a letter or a digit
 * becomes a space, then whitespace is collapsed and trimmed.
 *
 * "КАфе и РеСТОраНы" and "Кафе и рестораны=" both give "кафе и рестораны"; "Связь, Интернет и ТВ"
 * gives "связь интернет и тв"; "Такcи" with a Latin `c` gives "такси".
 */
fun categoryKey(text: String): String {
    val mapped = buildString(text.length) {
        for (char in foldLookAlikes(text.lowercase())) {
            val normalised = if (char == 'ё') 'е' else char
            append(if (normalised.isLetterOrDigit()) normalised else ' ')
        }
    }
    return mapped.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
}

/**
 * Latin letters that OCR returns in place of the Cyrillic letters they look like, mapped to those
 * Cyrillic letters. Case is kept: upper case maps to upper case and lower case to lower case
 * (lower-case `b` maps to `в`, so that a lower-cased key stays case-insensitive).
 */
private val LOOK_ALIKES: Map<Char, Char> = buildMap {
    val latin = "aceopxykmthb"
    val cyrillic = "асеорхукмтнв"
    for (i in latin.indices) {
        put(latin[i], cyrillic[i])
        put(latin[i].uppercaseChar(), cyrillic[i].uppercaseChar())
    }
}

/**
 * Replaces the Latin look-alikes of [LOOK_ALIKES] with their Cyrillic letters in every word of
 * [text] that contains at least one Cyrillic letter. A word is a maximal run of letters and digits;
 * all-Latin words, digits and every other character are kept as they are.
 */
internal fun foldLookAlikes(text: String): String {
    val result = StringBuilder(text.length)
    var start = 0
    while (start < text.length) {
        if (!text[start].isLetterOrDigit()) {
            result.append(text[start++])
            continue
        }
        var end = start
        while (end < text.length && text[end].isLetterOrDigit()) end++
        val word = text.substring(start, end)
        if (word.any(::isCyrillic)) {
            for (char in word) result.append(LOOK_ALIKES[char] ?: char)
        } else {
            result.append(word)
        }
        start = end
    }
    return result.toString()
}

private fun isCyrillic(char: Char): Boolean = char in 'Ѐ'..'ӿ'
