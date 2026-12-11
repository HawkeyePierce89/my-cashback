package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class MonthValidationTest {
    @Test
    fun currentAndNextMonthsAreWritable() {
        val current = YearMonth(2026, 6)
        assertNull(monthNotWritable(YearMonth(2026, 6), current))
        assertNull(monthNotWritable(YearMonth(2026, 7), current))
    }

    @Test
    fun previousMonthAndNextPlusOneAreRejected() {
        val current = YearMonth(2026, 6)
        for (target in listOf(YearMonth(2026, 5), YearMonth(2026, 8), YearMonth(2025, 6), YearMonth(2027, 6))) {
            assertEquals(StoreError.MonthNotWritable(target, current), monthNotWritable(target, current))
        }
    }

    @Test
    fun decemberRollsOverToJanuary() {
        val december = YearMonth(2026, 12)
        assertNull(monthNotWritable(YearMonth(2026, 12), december))
        assertNull(monthNotWritable(YearMonth(2027, 1), december))
        assertEquals(StoreError.MonthNotWritable(YearMonth(2026, 11), december), monthNotWritable(YearMonth(2026, 11), december))
        assertEquals(StoreError.MonthNotWritable(YearMonth(2027, 2), december), monthNotWritable(YearMonth(2027, 2), december))
        // A month of the right number in the wrong year is not the next month.
        assertEquals(StoreError.MonthNotWritable(YearMonth(2026, 1), december), monthNotWritable(YearMonth(2026, 1), december))
    }

    @Test
    fun januaryRejectsThePreviousDecember() {
        val january = YearMonth(2027, 1)
        assertEquals(StoreError.MonthNotWritable(YearMonth(2026, 12), january), monthNotWritable(YearMonth(2026, 12), january))
        assertNull(monthNotWritable(YearMonth(2027, 2), january))
    }

    @Test
    fun aRejectedWriteDoesNothing() = runTest {
        val store = testStore()
        val target = YearMonth(2027, 2)
        val result = store.writeForBank("Альфа", target, CURRENT) { bank, _ -> bank }
        assertEquals(StoreResult.Err(StoreError.MonthNotWritable(target, CURRENT)), result)
        assertEquals(emptyList(), store.banks().first())
        assertEquals(0L, store.recencyCounterValue())
    }

    @Test
    fun theMonthIsCheckedBeforeTheDatabaseIsOpened() = runTest {
        var opened = false
        val store = testStore { opened = true; inMemoryDriver() }
        val result = store.writeForBank("Альфа", YearMonth(2026, 11), CURRENT) { bank, _ -> bank }
        assertIs<StoreResult.Err>(result)
        assertEquals(false, opened)
    }

    @Test
    fun anAcceptedWriteCreatesTheBank() = runTest {
        val store = testStore()
        val bank = store.use("Альфа", month = YearMonth(2027, 1))
        assertEquals(listOf(bank), store.banks().first())
    }
}
