package ws.karmanov.mycashback.core.parser

/**
 * The comparison key of a category name: lowercase, `ё` becomes `е`, every character that is not a
 * letter or a digit becomes a space, then whitespace is collapsed and trimmed.
 *
 * "КАфе и РеСТОраНы" and "Кафе и рестораны=" both give "кафе и рестораны"; "Связь, Интернет и ТВ"
 * gives "связь интернет и тв".
 */
fun categoryKey(text: String): String {
    val mapped = buildString(text.length) {
        for (char in text.lowercase()) {
            val normalised = if (char == 'ё') 'е' else char
            append(if (normalised.isLetterOrDigit()) normalised else ' ')
        }
    }
    return mapped.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
}
