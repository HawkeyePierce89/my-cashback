package ws.karmanov.mycashback.ui.common

import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent

/** The placeholder for the number in a percent pattern resource, such as `%1$s%`. */
const val PERCENT_VALUE_PLACEHOLDER: String = "%1\$s"

/**
 * A percent as the user reads it: "5%", "1,5%" or, for an "up to" rate, the up-to word before it (as in "up to 7%").
 *
 * The text parts come from resources and are passed in, so the function needs no resources itself.
 *
 * @param percentPattern the pattern with [PERCENT_VALUE_PLACEHOLDER] where the number goes.
 * @param upToPrefix the word put before the percent, followed by a space, when [upTo] is true.
 */
fun formatPercent(percent: Percent, upTo: Boolean, percentPattern: String, upToPrefix: String): String {
    val number = percent.value.replace('.', ',')
    val text = percentPattern.replace(PERCENT_VALUE_PLACEHOLDER, number)
    return if (upTo) "$upToPrefix $text" else text
}

/**
 * A month as the user reads it: the month name and the year, as in "December 2026".
 *
 * @param names the 12 nominative month names from resources, January first.
 */
fun formatMonth(month: YearMonth, names: List<String>): String {
    require(names.size == 12) { "Expected 12 month names, got ${names.size}" }
    return "${names[month.month.ordinal]} ${month.year}"
}
