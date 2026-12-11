package ws.karmanov.mycashback.ui

import kotlinx.datetime.Month
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.ui.common.formatMonth
import ws.karmanov.mycashback.ui.common.formatPercent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FormattingTest {
    private val pattern = "%1\$s%"
    private val upTo = "до"

    private fun format(value: String, upTo: Boolean = false) =
        formatPercent(Percent.parse(value)!!, upTo, pattern, this.upTo)

    @Test
    fun formatsPercents() {
        assertEquals("5%", format("5"))
        assertEquals("до 7%", format("7", upTo = true))
        assertEquals("1,5%", format("1.5"))
        assertEquals("1,5%", format("1,5"))
        assertEquals("1,125%", format("1.125"))
        assertEquals("100%", format("100"))
    }

    @Test
    fun percentPatternComesFromTheCaller() {
        assertEquals("5 %", formatPercent(Percent.parse("5")!!, false, "%1\$s %", upTo))
        assertEquals("до 1,5 %", formatPercent(Percent.parse("1.5")!!, true, "%1\$s %", upTo))
    }

    private val names = listOf(
        "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
        "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь",
    )

    @Test
    fun formatsEveryMonthWithItsYear() {
        for ((index, month) in Month.entries.withIndex()) {
            assertEquals("${names[index]} 2026", formatMonth(YearMonth(2026, month), names))
        }
        assertEquals("Декабрь 2026", formatMonth(YearMonth(2026, 12), names))
        assertEquals("Январь 2027", formatMonth(YearMonth(2027, 1), names))
    }

    @Test
    fun monthNamesMustBeTwelve() {
        assertFailsWith<IllegalArgumentException> { formatMonth(YearMonth(2026, 1), names.dropLast(1)) }
    }
}
