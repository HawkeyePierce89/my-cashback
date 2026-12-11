package ws.karmanov.mycashback.core.parser

/**
 * A percentage found in a line of text.
 *
 * @property start the index of the first character of the match, including a leading "до".
 * @property end the index just after the `%` sign.
 */
internal data class PercentMatch(
    val percent: Percent,
    val upTo: Boolean,
    val start: Int,
    val end: Int,
)

/**
 * Finds cashback percentages in text.
 *
 * A percentage is an optional whole word "до" (any case), optional whitespace, a complete numeric
 * token, optional whitespace, then `%`.
 *
 * A complete numeric token is one or more digits, optionally followed by `.` or `,` and one or more
 * digits. It is never a suffix of a longer number: it may not be preceded by a digit, or by a
 * `.`/`,` that itself follows a digit. So "1.125%" yields 1.125 (never 125 or 25), "2025%" yields
 * the token 2025, which the range check then rejects (never 25), and "1.2.3%" yields nothing.
 * Accepted values lie in `(0, 100]` (see [Percent.parse]).
 */
internal object PercentMatcher {

    fun findAll(text: String): List<PercentMatch> {
        val matches = mutableListOf<PercentMatch>()
        var index = 0
        while (index < text.length) {
            if (!text[index].isAsciiDigit() || !canStartToken(text, index)) {
                index++
                continue
            }
            // Take the maximal run of digits and digit-separated `.`/`,`.
            var end = index
            var separators = 0
            while (end < text.length) {
                val char = text[end]
                if (char.isAsciiDigit()) {
                    end++
                } else if ((char == '.' || char == ',') && end + 1 < text.length && text[end + 1].isAsciiDigit()) {
                    separators++
                    end++
                } else {
                    break
                }
            }
            var sign = end
            while (sign < text.length && text[sign].isWhitespace()) sign++
            if (separators <= 1 && sign < text.length && text[sign] == '%') {
                val percent = Percent.parse(text.substring(index, end))
                if (percent != null) {
                    val upToStart = upToStart(text, index)
                    matches += PercentMatch(percent, upTo = upToStart != null, start = upToStart ?: index, end = sign + 1)
                }
                index = sign + 1
            } else {
                index = end
            }
        }
        return matches
    }

    private fun canStartToken(text: String, index: Int): Boolean {
        if (index == 0) return true
        val previous = text[index - 1]
        if (previous.isDigit()) return false
        if ((previous == '.' || previous == ',') && index >= 2 && text[index - 2].isDigit()) return false
        return true
    }

    /** The index of a whole-word "до" right before the token at [tokenStart], or `null`. */
    private fun upToStart(text: String, tokenStart: Int): Int? {
        var end = tokenStart
        while (end > 0 && text[end - 1].isWhitespace()) end--
        val start = end - 2
        if (start < 0) return null
        if (text[start].lowercaseChar() != 'д' || text[start + 1].lowercaseChar() != 'о') return null
        if (start > 0 && text[start - 1].isLetterOrDigit()) return null
        return start
    }
}
