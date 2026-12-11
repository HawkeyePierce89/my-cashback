@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.overview

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.testing.FailingDriver
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewHolderTest {
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)

    private class Fixture(
        val store: CashbackStore,
        val clock: FakeClock,
        val session: AppSession,
        val holder: OverviewHolder,
    ) {
        val state: OverviewState get() = holder.state.value
    }

    private fun TestScope.fixture(
        store: CashbackStore = testStore(),
        date: LocalDate = LocalDate(2026, 12, 11),
        hasScreenshotSource: Boolean = false,
    ): Fixture {
        val clock = FakeClock(date)
        val session = AppSession(store, clock, backgroundScope)
        val holder = OverviewHolder(store, session, backgroundScope, hasScreenshotSource)
        runCurrent()
        return Fixture(store, clock, session, holder)
    }

    private suspend fun CashbackStore.save(
        bank: String,
        month: YearMonth,
        category: String = "taxi",
        percent: String = "5",
        current: YearMonth = YearMonth(2026, 12),
    ): RuleId {
        val result = saveManualRule(bank, month, current, CategoryChoice.Known(category), Percent.parse(percent)!!, upTo = false)
        return assertIs<StoreResult.Ok<RuleId>>(result).value
    }

    private fun OverviewState.titles(): List<String> = groups.map { it.title }

    private fun OverviewState.bankNames(): List<String> = groups.flatMap { g -> g.lines.map { it.bank.name } }

    @Test
    fun showsTheCurrentMonthAndSwitchesToTheNextOne() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        store.save("Тинькофф", january, "pharmacies")
        val f = fixture(store)

        assertEquals(december, f.state.month)
        assertEquals(MonthChoice.CURRENT, f.state.monthChoice)
        assertTrue(f.state.nextMonthAvailable)
        assertTrue(f.state.loaded)
        assertEquals(listOf("Такси"), f.state.titles())

        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(january, f.state.month)
        assertEquals(MonthChoice.NEXT, f.state.monthChoice)
        assertEquals(listOf("Аптеки"), f.state.titles())

        f.holder.selectMonth(MonthChoice.CURRENT)
        runCurrent()
        assertEquals(december, f.state.month)
        assertEquals(listOf("Такси"), f.state.titles())
    }

    @Test
    fun theSwitchIsHiddenWhenTheNextMonthHasNoRules() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = fixture(store)
        assertFalse(f.state.nextMonthAvailable)

        // Selecting the next month without rules keeps the current one.
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(december, f.state.month)

        store.save("Альфа", january)
        runCurrent()
        assertTrue(f.state.nextMonthAvailable)
    }

    @Test
    fun fallsBackToTheCurrentMonthWhenTheNextMonthLosesItsLastRule() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val only = store.save("Альфа", january, "pharmacies")
        val f = fixture(store)
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(january, f.state.month)

        store.deleteRule(only)
        runCurrent()

        assertEquals(december, f.state.month)
        assertFalse(f.state.nextMonthAvailable)
        assertEquals(listOf("Такси"), f.state.titles())

        // New rules in the next month do not switch back on their own.
        store.save("Альфа", january, "fuel")
        runCurrent()
        assertTrue(f.state.nextMonthAvailable)
        assertEquals(december, f.state.month)
    }

    @Test
    fun fallsBackWhenTheCurrentMonthMovesPastTheShownMonth() = runTest {
        val store = testStore()
        store.save("Альфа", YearMonth(2026, 11), current = YearMonth(2026, 11))
        store.save("Альфа", december, "pharmacies", current = YearMonth(2026, 11))
        val f = fixture(store, date = LocalDate(2026, 11, 30))
        assertEquals(YearMonth(2026, 11), f.state.month)
        assertEquals(listOf("Такси"), f.state.titles())

        f.clock.date = LocalDate(2026, 12, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(december, f.state.month)
        assertEquals(december, f.state.currentMonth)
        assertEquals(MonthChoice.CURRENT, f.state.monthChoice)
        assertEquals(listOf("Аптеки"), f.state.titles())
    }

    @Test
    fun theShownNextMonthBecomesTheCurrentOneAcrossAYearBoundary() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        store.save("Альфа", january, "pharmacies")
        val f = fixture(store, date = LocalDate(2026, 12, 31))
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(january, f.state.month)

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(january, f.state.month)
        assertEquals(MonthChoice.CURRENT, f.state.monthChoice)
        assertFalse(f.state.nextMonthAvailable)
        assertEquals(listOf("Аптеки"), f.state.titles())
    }

    @Test
    fun showMonthShowsTheMonthOfASavedImport() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = fixture(store)

        // The import's rules are saved, and the request comes before the overview has seen them.
        store.save("Тинькофф", january, "pharmacies")
        f.holder.showMonth(january)
        runCurrent()

        assertEquals(january, f.state.month)
        assertEquals(listOf("Аптеки"), f.state.titles())

        f.holder.showMonth(december)
        runCurrent()
        assertEquals(december, f.state.month)

        // A month that cannot be shown leaves the current one.
        f.holder.showMonth(YearMonth(2027, 5))
        runCurrent()
        assertEquals(december, f.state.month)
    }

    @Test
    fun searchIsDebouncedSoIntermediateQueriesDoNotReachTheStore() = runTest {
        lateinit var driver: CountingDriver
        val store = testStore(openDriver = { CountingDriver(inMemoryDriver()).also { driver = it } })
        store.save("Альфа", december, "taxi")
        store.save("Альфа", december, "pharmacies")
        val f = fixture(store)
        assertEquals(listOf("Аптеки", "Такси"), f.state.titles())
        val before = driver.overviewReads

        f.holder.onQueryChange("т")
        advanceTimeBy(100)
        f.holder.onQueryChange("та")
        advanceTimeBy(100)
        f.holder.onQueryChange("так")
        assertEquals("так", f.state.query, "the typed text is shown at once")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertEquals(before, driver.overviewReads, "nothing is queried before the debounce ends")
        assertEquals(listOf("Аптеки", "Такси"), f.state.titles())

        advanceTimeBy(2)
        runCurrent()
        assertEquals(before + 1, driver.overviewReads, "only the last query reaches the store")
        assertEquals(listOf("Такси"), f.state.titles())
        assertFalse(f.state.noResults)
    }

    @Test
    fun clearQueryShowsEveryGroupAtOnce() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        store.save("Альфа", december, "pharmacies")
        val f = fixture(store)
        f.holder.onQueryChange("аптек")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertEquals(listOf("Аптеки"), f.state.titles())

        f.holder.clearQuery()
        runCurrent()

        assertEquals("", f.state.query)
        assertEquals(listOf("Аптеки", "Такси"), f.state.titles())
    }

    @Test
    fun aQueryWithoutMatchesReportsNoResults() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = fixture(store)

        f.holder.onQueryChange("зоомагазин")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS + 1)
        runCurrent()

        assertTrue(f.state.groups.isEmpty())
        assertTrue(f.state.noResults)
        assertFalse(f.state.isEmpty)

        f.holder.onQueryChange("   ")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertFalse(f.state.noResults)
        assertEquals(listOf("Такси"), f.state.titles())
    }

    @Test
    fun theHintListsTheBanksWithoutRulesInTheShownMonth() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        store.save("Тинькофф", january)
        val f = fixture(store)

        assertEquals(listOf("Тинькофф"), f.state.banksWithoutRules.map { it.name })
        assertEquals(listOf("Альфа"), f.state.bankNames())

        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(listOf("Альфа"), f.state.banksWithoutRules.map { it.name })
        assertEquals(listOf("Тинькофф"), f.state.bankNames())
    }

    @Test
    fun theEmptyStateIsShownOnlyWithoutAnyBank() = runTest {
        val f = fixture()
        assertTrue(f.state.isEmpty)
        assertTrue(f.state.loaded)
        assertTrue(f.state.groups.isEmpty())

        val id = f.store.save("Альфа", january)
        runCurrent()
        assertFalse(f.state.isEmpty, "a bank without rules this month is not the empty state")
        assertEquals(listOf("Альфа"), f.state.banksWithoutRules.map { it.name })

        f.store.deleteRule(id)
        runCurrent()
        assertFalse(f.state.isEmpty, "the bank is still there")
    }

    @Test
    fun addOpensTheManualEditorWithoutASource() = runTest {
        val f = fixture(hasScreenshotSource = false)

        assertEquals(AddDecision.ManualEditor(AddPrefill()), f.holder.onAddClicked())
        assertEquals(
            AddDecision.ManualEditor(AddPrefill("Альфа", december)),
            f.holder.onAddForBank(Bank(BankId(1), "Альфа")),
        )
    }

    @Test
    fun addOffersTheChooserWithASource() = runTest {
        val store = testStore()
        store.save("Альфа", january)
        val f = fixture(store, hasScreenshotSource = true)
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()

        assertEquals(AddDecision.ChooseSource(AddPrefill()), f.holder.onAddClicked())
        assertEquals(
            AddDecision.ChooseSource(AddPrefill("Альфа", january)),
            f.holder.onAddForBank(Bank(BankId(1), "Альфа")),
        )
    }

    @Test
    fun aFlowFailureBecomesAMessageNotACrash() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        store.save("Альфа", december)
        val f = fixture(store)
        assertEquals(listOf("Такси"), f.state.titles())
        assertNull(f.state.message)

        driver.failing = true
        f.holder.onQueryChange("так")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS + 1)
        runCurrent()

        assertEquals(UiMessage.StorageFailure, f.state.message)
        f.holder.messageShown()
        assertNull(f.state.message)

        // The next query reads again.
        driver.failing = false
        f.holder.onQueryChange("такси")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNull(f.state.message)
        assertEquals(listOf("Такси"), f.state.titles())
    }

    @Test
    fun aFailedFirstReadIsRetriedByTheNextQuery() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        store.save("Альфа", december)

        // Every read at start fails, the months with rules included.
        driver.failing = true
        val f = fixture(store)
        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertFalse(f.state.loaded)
        f.holder.messageShown()

        // The shown month was still resolved, so the next query reads the overview again.
        driver.failing = false
        f.holder.onQueryChange("такси")
        advanceTimeBy(SEARCH_DEBOUNCE_MILLIS + 1)
        runCurrent()
        assertNull(f.state.message)
        assertTrue(f.state.loaded)
        assertEquals(december, f.state.month)
        assertEquals(listOf("Такси"), f.state.titles())
    }

    @Test
    fun aStoreThatCannotOpenGivesAMessage() = runTest {
        val f = fixture(store = testStore(openDriver = { error("cannot open (test)") }))

        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertFalse(f.state.isEmpty)
        assertFalse(f.state.loaded)
    }
}

/** Counts the reads of the `overview` query, so a test can tell which searches reached the store. */
private class CountingDriver(private val delegate: SqlDriver) : SqlDriver by delegate {
    var overviewReads: Int = 0
        private set

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        if ("bank_last_used" in sql) overviewReads++
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}
