package ws.karmanov.mycashback.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class OverviewFlowTest {
    /** One emission as the test compares it: the groups, then the banks without rules. */
    private fun MonthOverview.snapshot(): List<String> = summary() + ("without rules: " + banksWithoutRules.joinToString { it.name })

    @Test
    fun theOverviewReEmitsAfterEveryChange() = runTest {
        val store = testStore()
        val emissions = mutableListOf<List<String>>()
        backgroundScope.launch { store.overview(CURRENT).collect { emissions += it.snapshot() } }
        runCurrent()

        // A saved import.
        val alfa = store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        runCurrent()
        // A manual add.
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("3"), false).ok()
        runCurrent()
        // A manual update of the same category replaces the rule.
        store.saveManualRule("Тинькофф", CURRENT, CURRENT, CategoryChoice.Known("pharmacies"), pct("4"), false).ok()
        runCurrent()
        // A rule delete.
        val updated = store.rules(store.bankNamed("Тинькофф").id, CURRENT).single().id
        store.deleteRule(updated).ok()
        runCurrent()
        // A bank rename.
        store.renameBank(alfa.id, "Альфа-Банк").ok()
        runCurrent()
        // A bank delete.
        store.deleteBank(store.bankNamed("Тинькофф").id).ok()
        runCurrent()
        // Cleanup of past months, from a later "current" month.
        store.deletePastMonths(YearMonth(2027, 1))
        runCurrent()

        assertEquals(
            listOf(
                listOf("without rules: "),
                listOf("Такси: Альфа 5*", "without rules: "),
                listOf("Аптеки: Тинькофф 3*", "Такси: Альфа 5*", "without rules: "),
                listOf("Аптеки: Тинькофф 4*", "Такси: Альфа 5*", "without rules: "),
                listOf("Такси: Альфа 5*", "without rules: Тинькофф"),
                listOf("Такси: Альфа-Банк 5*", "without rules: Тинькофф"),
                listOf("Такси: Альфа-Банк 5*", "without rules: "),
                listOf("without rules: Альфа-Банк"),
            ),
            emissions,
        )
    }

    @Test
    fun aSearchFlowReEmitsWithTheFilterApplied() = runTest {
        val store = testStore()
        val emissions = mutableListOf<List<String>>()
        backgroundScope.launch { store.overview(CURRENT, "такси").collect { emissions += it.snapshot() } }
        runCurrent()

        store.saveImport("Альфа", CURRENT, CURRENT, listOf(entry("Аптеки", "3"))).ok()
        runCurrent()
        store.saveImport("Тинькофф", CURRENT, CURRENT, listOf(entry("Такси", "5"))).ok()
        runCurrent()

        assertEquals(
            listOf(
                listOf("without rules: "),
                listOf("without rules: "),
                listOf("Такси: Тинькофф 5*", "without rules: "),
            ),
            emissions,
        )
    }

    @Test
    fun changesToAnotherMonthStillReEmitTheSameOverview() = runTest {
        val store = testStore()
        val emissions = mutableListOf<List<String>>()
        backgroundScope.launch { store.overview(CURRENT).collect { emissions += it.snapshot() } }
        runCurrent()

        store.saveImport("Альфа", YearMonth(2027, 1), CURRENT, listOf(entry("Такси", "5"))).ok()
        runCurrent()

        // The query watches whole tables, so it re-emits; the CURRENT month is unchanged apart from the new bank.
        assertEquals(listOf(listOf("without rules: "), listOf("without rules: Альфа")), emissions)
    }
}
