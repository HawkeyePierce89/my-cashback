package ws.karmanov.mycashback.ui.editor

import ws.karmanov.mycashback.core.parser.Percent

/** Why the typed percent cannot be saved. */
enum class PercentError {
    /** Nothing was typed. */
    EMPTY,

    /** The text is not a number with an optional comma or dot fraction. */
    MALFORMED,

    /** The number is outside `(0, 100]`. */
    OUT_OF_RANGE,
}

/** A number with an optional fraction, as [Percent.parse] reads it, without the range check. */
private val NUMBER = Regex("""[0-9]+([.,][0-9]+)?""")

/**
 * The percent input of the rule editor and of an import row.
 *
 * The text is trimmed and parsed through [Percent.parse], so a comma and a dot are both accepted.
 * [error] is always computed; [shownError] hides it until the user has edited the field, so a new,
 * empty field does not open with an error.
 *
 * @property text the text as typed.
 * @property edited the user has changed the text at least once.
 */
data class PercentField(
    val text: String = "",
    val edited: Boolean = false,
) {
    /** The parsed percent, or null when [error] is set. */
    val percent: Percent? = Percent.parse(text.trim())

    /** Why the text is not a valid percent, or null when [percent] is set. */
    val error: PercentError? = when {
        percent != null -> null
        text.isBlank() -> PercentError.EMPTY
        NUMBER.matches(text.trim()) -> PercentError.OUT_OF_RANGE
        else -> PercentError.MALFORMED
    }

    /** The inline error to show: [error] once the field was edited. */
    val shownError: PercentError? get() = error.takeIf { edited }

    /** The field after the user typed [text]. */
    fun onTextChange(text: String): PercentField = PercentField(text, edited = true)

    companion object {
        /** A field preloaded with [percent], in the comma form the user types. */
        fun of(percent: Percent): PercentField = PercentField(percent.value.replace('.', ','))
    }
}
