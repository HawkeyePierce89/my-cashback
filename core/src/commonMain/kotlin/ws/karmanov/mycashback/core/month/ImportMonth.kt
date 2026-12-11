package ws.karmanov.mycashback.core.month

import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import kotlinx.datetime.yearMonth

/**
 * The month an import is offered for.
 *
 * @property default the month preselected for the user.
 * @property choices the months the user may pick from: always `[current, next]`.
 */
data class ImportMonthChoice(
    val default: YearMonth,
    val choices: List<YearMonth>,
)

/** An import defaults to the next month when at most this many days, today included, remain. */
internal const val NEXT_MONTH_THRESHOLD_DAYS: Int = 10

/**
 * Picks the month a screenshot import applies to.
 *
 * `choices` is always `[current month, next month]`; December rolls over to January of the next year.
 *
 * The default is the next month when both hold:
 * - the days remaining in the current month, today included (`daysInMonth - day + 1`), are at most
 *   [NEXT_MONTH_THRESHOLD_DAYS] (10), and
 * - the bank already has categories for the current month ([bankHasCurrentMonthCategories]), so the
 *   screenshot can only be showing next month's selection.
 *
 * Otherwise the default is the current month. With the 10-day threshold the default switches on:
 * - the 22nd of a 31-day month,
 * - the 21st of a 30-day month,
 * - the 19th of a 28-day February,
 * - the 20th of a 29-day February.
 */
fun importMonthChoice(today: LocalDate, bankHasCurrentMonthCategories: Boolean): ImportMonthChoice {
    val current = today.yearMonth
    val next = current.plusMonth()
    val daysLeftIncludingToday = current.numberOfDays - today.day + 1
    val preferNext = bankHasCurrentMonthCategories && daysLeftIncludingToday <= NEXT_MONTH_THRESHOLD_DAYS
    return ImportMonthChoice(
        default = if (preferNext) next else current,
        choices = listOf(current, next),
    )
}
