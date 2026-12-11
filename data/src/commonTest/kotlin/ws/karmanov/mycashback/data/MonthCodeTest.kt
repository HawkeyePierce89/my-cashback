package ws.karmanov.mycashback.data

import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MonthCodeTest {
    @Test
    fun encodesYearTimesHundredPlusMonth() {
        assertEquals(202612L, YearMonth(2026, 12).toMonthCode())
        assertEquals(202701L, YearMonth(2027, 1).toMonthCode())
    }

    @Test
    fun roundTrip() {
        for (year in listOf(1999, 2026, 2027, 2100)) {
            for (month in 1..12) {
                val ym = YearMonth(year, month)
                assertEquals(ym, monthFromCode(ym.toMonthCode()))
            }
        }
    }

    @Test
    fun ordersAcrossAYearBoundary() {
        val december = YearMonth(2026, 12).toMonthCode()
        val january = YearMonth(2027, 1).toMonthCode()
        val november = YearMonth(2026, 11).toMonthCode()
        assertTrue(november < december)
        assertTrue(december < january)
    }
}
