package ws.karmanov.mycashback.core.parser

import kotlin.jvm.JvmInline

/**
 * One cashback category read from a screenshot.
 *
 * @property name the display name as shown on the screenshot.
 * @property key the comparison key of [name] (see [categoryKey]).
 * @property percent the cashback rate.
 * @property upTo whether the rate was written as "до N%" (up to N%).
 * @property selected whether the category is selected (not dimmed) on the screenshot.
 * @property baseRate whether this is the base rate for all other purchases ("Все покупки").
 */
internal data class CashbackEntry(
    val name: String,
    val key: String,
    val percent: Percent,
    val upTo: Boolean,
    val selected: Boolean,
    val baseRate: Boolean,
)

/**
 * A cashback rate in `(0, 100]`, held exactly as its canonical decimal string.
 *
 * The canonical form uses `.` as the separator, has no leading zeros in the integer part and no
 * trailing zeros in the fraction, and keeps every recognised decimal: "1,125" becomes "1.125" and
 * "1.50" becomes "1.5". Equality is exact on that string, so "1.50" equals "1.5".
 */
@JvmInline
value class Percent private constructor(val value: String) {

    override fun toString(): String = value

    companion object {
        /**
         * Parses a numeric token: one or more ASCII digits, optionally followed by `.` or `,` and one
         * or more digits. Returns `null` for any other text or for a value outside `(0, 100]`; the
         * range is checked exactly on the digits.
         */
        fun parse(token: String): Percent? {
            val separator = token.indexOfFirst { it == '.' || it == ',' }
            val integerDigits = if (separator < 0) token else token.substring(0, separator)
            val fractionDigits = if (separator < 0) "" else token.substring(separator + 1)
            if (integerDigits.isEmpty() || !integerDigits.all { it.isAsciiDigit() }) return null
            if (separator >= 0 && (fractionDigits.isEmpty() || !fractionDigits.all { it.isAsciiDigit() })) return null

            val integer = integerDigits.trimStart('0')
            val fraction = fractionDigits.trimEnd('0')
            if (integer.isEmpty() && fraction.isEmpty()) return null
            if (integer.length > 3) return null
            if (integer.length == 3 && (integer != "100" || fraction.isNotEmpty())) return null

            val canonical = integer.ifEmpty { "0" } + if (fraction.isEmpty()) "" else ".$fraction"
            return Percent(canonical)
        }
    }
}

internal fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
