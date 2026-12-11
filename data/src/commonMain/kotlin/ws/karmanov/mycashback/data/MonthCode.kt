package ws.karmanov.mycashback.data

import kotlinx.datetime.YearMonth
import kotlinx.datetime.number

/**
 * The `cashback_rule.month` encoding of this month: `year * 100 + month`. Codes sort and compare in
 * calendar order, across year boundaries too.
 */
internal fun YearMonth.toMonthCode(): Long = year * 100L + month.number

/** The month encoded by [code] (see [toMonthCode]). */
internal fun monthFromCode(code: Long): YearMonth = YearMonth((code / 100).toInt(), (code % 100).toInt())
