package ws.karmanov.mycashback.core.month

import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class ImportMonthTest {

    private fun choice(year: Int, month: Int, day: Int, bankHasCategories: Boolean = true) =
        importMonthChoice(LocalDate(year, month, day), bankHasCategories)

    @Test
    fun choicesAreAlwaysCurrentThenNext() {
        val dates = listOf(
            LocalDate(2026, 3, 1),
            LocalDate(2026, 3, 15),
            LocalDate(2026, 3, 31),
            LocalDate(2027, 2, 28),
            LocalDate(2028, 2, 29),
            LocalDate(2026, 11, 30),
        )
        for (date in dates) {
            for (bankHasCategories in listOf(true, false)) {
                val result = importMonthChoice(date, bankHasCategories)
                val current = YearMonth(date.year, date.month)
                assertEquals(
                    listOf(current, current.next()),
                    result.choices,
                    "choices for $date, bankHasCategories=$bankHasCategories",
                )
            }
        }
    }

    @Test
    fun defaultIsCurrentMonthWhenBankHasNoCategoriesEvenOnLastDay() {
        assertEquals(YearMonth(2026, 3), choice(2026, 3, 31, bankHasCategories = false).default)
        assertEquals(YearMonth(2026, 3), choice(2026, 3, 22, bankHasCategories = false).default)
        assertEquals(YearMonth(2026, 12), choice(2026, 12, 31, bankHasCategories = false).default)
        assertEquals(YearMonth(2027, 2), choice(2027, 2, 28, bankHasCategories = false).default)
    }

    @Test
    fun thirtyOneDayMonthSwitchesFromThe22nd() {
        assertEquals(YearMonth(2026, 3), choice(2026, 3, 21).default)
        assertEquals(YearMonth(2026, 4), choice(2026, 3, 22).default)
        assertEquals(YearMonth(2026, 4), choice(2026, 3, 31).default)
    }

    @Test
    fun thirtyDayMonthSwitchesFromThe21st() {
        assertEquals(YearMonth(2026, 4), choice(2026, 4, 20).default)
        assertEquals(YearMonth(2026, 5), choice(2026, 4, 21).default)
        assertEquals(YearMonth(2026, 5), choice(2026, 4, 30).default)
    }

    @Test
    fun february28DaysSwitchesFromThe19th() {
        assertEquals(YearMonth(2027, 2), choice(2027, 2, 18).default)
        assertEquals(YearMonth(2027, 3), choice(2027, 2, 19).default)
    }

    @Test
    fun february29DaysSwitchesFromThe20th() {
        assertEquals(YearMonth(2028, 2), choice(2028, 2, 19).default)
        assertEquals(YearMonth(2028, 3), choice(2028, 2, 20).default)
    }

    @Test
    fun december31stRollsOverToJanuaryOfNextYear() {
        val result = choice(2026, 12, 31)
        assertEquals(YearMonth(2027, 1), result.default)
        assertEquals(listOf(YearMonth(2026, 12), YearMonth(2027, 1)), result.choices)
    }

    @Test
    fun earlyDecemberChoicesStillRollOverToJanuary() {
        val result = choice(2026, 12, 2)
        assertEquals(YearMonth(2026, 12), result.default)
        assertEquals(listOf(YearMonth(2026, 12), YearMonth(2027, 1)), result.choices)
    }

    private fun YearMonth.next(): YearMonth =
        if (month.ordinal == 11) YearMonth(year + 1, 1) else YearMonth(year, month.ordinal + 2)
}
