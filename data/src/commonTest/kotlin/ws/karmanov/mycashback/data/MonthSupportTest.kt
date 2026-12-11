package ws.karmanov.mycashback.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MonthSupportTest {
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)
    private val february = YearMonth(2027, 2)

    @Test
    fun deletePastMonthsAcrossAYearBoundary() = runTest {
        val store = testStore()
        // Written while December was the current month.
        val alfa = store.saveImport("Альфа", december, december, listOf(entry("Такси", "5"), entry("Аптеки", "3"))).ok()
        store.saveImport("Альфа", january, december, listOf(entry("Такси", "6"))).ok()
        val tinkoff = store.saveImport("Тинькофф", december, december, listOf(entry("Кафе", "4"))).ok()
        // Written once January is the current month.
        store.saveManualRule("Альфа", february, january, CategoryChoice.Known("taxi"), pct("7"), false).ok()
        val banksBefore = store.banks().first()
        val counterBefore = store.recencyCounterValue()

        assertEquals(3, store.deletePastMonths(january))

        assertEquals(emptyList(), store.rules(alfa.id, december))
        assertEquals(emptyList(), store.rules(tinkoff.id, december))
        assertEquals(listOf("Такси" to "6"), store.ruleSummary(alfa.id, january))
        assertEquals(listOf("Такси" to "7"), store.ruleSummary(alfa.id, february))
        // Tinkoff has no rules left but stays, and the cleanup is not a use.
        assertEquals(banksBefore, store.banks().first())
        assertTrue(tinkoff in store.banks().first())
        assertEquals(counterBefore, store.recencyCounterValue())

        assertEquals(0, store.deletePastMonths(january))
    }

    @Test
    fun deletePastMonthsOnAnEmptyStore() = runTest {
        assertEquals(0, testStore().deletePastMonths(january))
    }

    @Test
    fun monthsWithRulesIsASubsetOfCurrentAndNext() = runTest {
        val store = testStore()
        assertEquals(emptySet(), store.monthsWithRules(december))

        store.saveImport("Альфа", january, december, listOf(entry("Такси", "5"))).ok()
        assertEquals(setOf(january), store.monthsWithRules(december))

        store.saveImport("Тинькофф", december, december, listOf(entry("Аптеки", "3"))).ok()
        assertEquals(setOf(december, january), store.monthsWithRules(december))

        // From January on, December is past and February has nothing yet.
        assertEquals(setOf(january), store.monthsWithRules(january))
        store.saveManualRule("Альфа", february, january, CategoryChoice.Known("taxi"), pct("7"), false).ok()
        assertEquals(setOf(january, february), store.monthsWithRules(january))
    }

    @Test
    fun aMonthWhoseRulesAreClearedHasNoRules() = runTest {
        val store = testStore()
        store.saveImport("Альфа", december, december, listOf(entry("Такси", "5"))).ok()
        store.saveImport("Альфа", december, december, emptyList()).ok()
        assertEquals(emptySet(), store.monthsWithRules(december))
        assertFalse(store.bankHasRules("Альфа", december))
    }

    @Test
    fun bankHasRules() = runTest {
        val store = testStore()
        store.saveImport("Альфа", december, december, listOf(entry("Такси", "5"))).ok()
        store.saveImport("Тинькофф", january, december, listOf(entry("Аптеки", "3"))).ok()

        assertTrue(store.bankHasRules("Альфа", december))
        assertTrue(store.bankHasRules("  АЛЬФА ", december))
        assertFalse(store.bankHasRules("Альфа", january))
        assertFalse(store.bankHasRules("Тинькофф", december))
        assertTrue(store.bankHasRules("Тинькофф", january))
        assertFalse(store.bankHasRules("Сбер", december))
        assertFalse(store.bankHasRules("   ", december))
        // A read never creates a bank.
        assertEquals(listOf("Тинькофф", "Альфа"), store.banks().first().map { it.name })
    }
}
