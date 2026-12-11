package ws.karmanov.mycashback.ui.banks

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.overview.MonthChoice
import ws.karmanov.mycashback.ui.testing.FailingDriver
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BankDetailHolderTest {
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)

    private class Fixture(
        val store: CashbackStore,
        val clock: FakeClock,
        val session: AppSession,
        val holder: BankDetailHolder,
        val events: List<BankDetailEvent>,
    ) {
        val state: BankDetailState get() = holder.state.value
    }

    private fun TestScope.fixture(
        store: CashbackStore,
        bankId: BankId,
        date: LocalDate = LocalDate(2026, 12, 11),
        month: YearMonth? = null,
    ): Fixture {
        val clock = FakeClock(date)
        val session = AppSession(store, clock, backgroundScope)
        val holder = BankDetailHolder(store, session, backgroundScope, bankId, month)
        val events = mutableListOf<BankDetailEvent>()
        backgroundScope.launch { holder.events.toList(events) }
        runCurrent()
        return Fixture(store, clock, session, holder, events)
    }

    private suspend fun CashbackStore.save(
        bank: String,
        month: YearMonth,
        category: String = "taxi",
        current: YearMonth = december,
    ): RuleId {
        val result = saveManualRule(bank, month, current, CategoryChoice.Known(category), Percent.parse("5")!!, upTo = false)
        return assertIs<StoreResult.Ok<RuleId>>(result).value
    }

    private suspend fun CashbackStore.bankId(name: String): BankId = banks().first().single { it.name == name }.id

    private fun BankDetailState.titles(): List<String> = rules.map { it.displayName }

    @Test
    fun showsTheBanksRulesForTheMonthAndSwitchesToTheNextOne() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        store.save("Альфа", december, CategoryDictionary.BASE_RATE_ID)
        store.save("Альфа", december, "pharmacies")
        store.save("Альфа", january, "fuel")
        store.save("Тинькофф", december, "restaurants")
        val f = fixture(store, store.bankId("Альфа"))

        assertEquals("Альфа", f.state.bank?.name)
        assertEquals(december, f.state.month)
        assertEquals(MonthChoice.CURRENT, f.state.monthChoice)
        assertTrue(f.state.loaded)
        assertTrue(f.state.nextMonthAvailable)
        assertEquals("Всё остальное", f.state.titles().first(), "the base rate comes first")
        assertEquals(listOf("Аптеки", "Такси"), f.state.titles().drop(1))

        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(january, f.state.month)
        assertEquals(MonthChoice.NEXT, f.state.monthChoice)
        assertEquals(1, f.state.titles().size)
        assertEquals(AddPrefill("Альфа", january), f.holder.addPrefill())

        f.holder.selectMonth(MonthChoice.CURRENT)
        runCurrent()
        assertEquals(december, f.state.month)
        assertEquals(3, f.state.titles().size)
        assertEquals(AddPrefill("Альфа", december), f.holder.addPrefill())
    }

    @Test
    fun theSwitchIsHiddenWhenOnlyAnotherBankHasNextMonthRules() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        store.save("Тинькофф", january)
        val f = fixture(store, store.bankId("Альфа"))

        assertFalse(f.state.nextMonthAvailable)
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(december, f.state.month)

        store.save("Альфа", january, "pharmacies")
        runCurrent()
        assertTrue(f.state.nextMonthAvailable)
        assertEquals(december, f.state.month, "new rules do not switch the month on their own")
    }

    @Test
    fun fallsBackToTheCurrentMonthWhenTheNextMonthLosesTheBanksLastRule() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val only = store.save("Альфа", january, "pharmacies")
        store.save("Тинькофф", january)
        val f = fixture(store, store.bankId("Альфа"))
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(january, f.state.month)

        store.deleteRule(only)
        runCurrent()

        assertEquals(december, f.state.month)
        assertFalse(f.state.nextMonthAvailable)
        assertEquals(listOf("Такси"), f.state.titles())

        store.save("Альфа", january, "fuel")
        runCurrent()
        assertEquals(december, f.state.month, "the next month is not shown again on its own")
    }

    @Test
    fun theShownNextMonthBecomesTheCurrentOneAcrossAYearBoundary() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        store.save("Альфа", january, "pharmacies")
        val f = fixture(store, store.bankId("Альфа"), date = LocalDate(2026, 12, 31))
        f.holder.selectMonth(MonthChoice.NEXT)
        runCurrent()
        assertEquals(january, f.state.month)

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(january, f.state.month)
        assertEquals(january, f.state.currentMonth)
        assertEquals(MonthChoice.CURRENT, f.state.monthChoice)
        assertFalse(f.state.nextMonthAvailable)
        assertEquals(listOf("Аптеки"), f.state.titles())
    }

    @Test
    fun theCurrentMonthMovingOnShowsTheNewCurrentMonth() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        val f = fixture(store, store.bankId("Альфа"), date = LocalDate(2026, 12, 31))
        assertEquals(listOf("Такси"), f.state.titles())

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(january, f.state.month)
        assertTrue(f.state.rules.isEmpty())
        assertTrue(f.state.loaded)
        assertEquals("Альфа", f.state.bank?.name, "a bank without rules stays open")
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun deletesARule() = runTest {
        val store = testStore()
        val taxi = store.save("Альфа", december, "taxi")
        store.save("Альфа", december, "pharmacies")
        val f = fixture(store, store.bankId("Альфа"))
        assertEquals(listOf("Аптеки", "Такси"), f.state.titles())

        f.holder.deleteRule(taxi)
        runCurrent()
        assertEquals(listOf("Аптеки"), f.state.titles())
        assertNull(f.state.message)

        // A rule that is already gone is not an error.
        f.holder.deleteRule(taxi)
        runCurrent()
        assertNull(f.state.message)
    }

    @Test
    fun renamesTheBank() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = fixture(store, store.bankId("Альфа"))

        f.holder.startRename()
        assertEquals(RenameDialogState("Альфа"), f.state.rename)
        f.holder.onRenameTextChange("  Альфа   Банк ")
        f.holder.confirmRename()
        runCurrent()

        assertNull(f.state.rename)
        assertEquals("Альфа Банк", f.state.bank?.name)
        assertEquals(listOf("Альфа Банк"), store.banks().first().map { it.name })
        assertTrue(f.events.isEmpty())
    }

    @Test
    fun aTakenNameKeepsTheDialogWithAMessageNamingTheOtherBank() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        store.save("Тинькофф", december)
        val f = fixture(store, store.bankId("Альфа"))

        f.holder.startRename()
        f.holder.onRenameTextChange("тинькофф")
        f.holder.confirmRename()
        runCurrent()

        val dialog = assertNotNull(f.state.rename)
        assertEquals(UiMessage.BankNameTaken("Тинькофф"), dialog.error)
        assertEquals("тинькофф", dialog.text)
        assertFalse(dialog.saving)
        assertEquals("Альфа", f.state.bank?.name)

        // Typing clears the error; cancelling closes the dialog without renaming.
        f.holder.onRenameTextChange("Тинькофф 2")
        assertNull(f.state.rename?.error)
        f.holder.cancelRename()
        assertNull(f.state.rename)
        runCurrent()
        assertEquals(setOf("Альфа", "Тинькофф"), store.banks().first().map { it.name }.toSet())
    }

    @Test
    fun anEmptyNameIsRejectedInline() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = fixture(store, store.bankId("Альфа"))

        f.holder.startRename()
        f.holder.onRenameTextChange("   ")
        f.holder.confirmRename()
        runCurrent()

        assertEquals(UiMessage.EmptyBankName, f.state.rename?.error)
        assertEquals("Альфа", f.state.bank?.name)
    }

    @Test
    fun deletesTheBankOnlyAfterConfirmation() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        store.save("Альфа", january, "pharmacies")
        store.save("Тинькофф", december)
        val f = fixture(store, store.bankId("Альфа"))

        // Confirming without a request does nothing.
        f.holder.confirmDeleteBank()
        runCurrent()
        assertEquals(2, store.banks().first().size)

        f.holder.requestDeleteBank()
        assertTrue(f.state.confirmDelete)
        f.holder.cancelDeleteBank()
        assertFalse(f.state.confirmDelete)
        runCurrent()
        assertEquals(2, store.banks().first().size)
        assertTrue(f.events.isEmpty())

        f.holder.requestDeleteBank()
        f.holder.confirmDeleteBank()
        runCurrent()

        assertFalse(f.state.confirmDelete)
        assertEquals(listOf("Тинькофф"), store.banks().first().map { it.name })
        assertEquals(listOf<BankDetailEvent>(BankDetailEvent.Closed), f.events, "closed once, not again for the vanished bank")
    }

    @Test
    fun theBankDisappearingClosesTheScreen() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val id = store.bankId("Альфа")
        val f = fixture(store, id)
        assertTrue(f.events.isEmpty())

        store.deleteBank(id)
        runCurrent()

        assertEquals(listOf<BankDetailEvent>(BankDetailEvent.Closed), f.events)
    }

    @Test
    fun anUnknownBankClosesTheScreen() = runTest {
        val f = fixture(testStore(), BankId(42))

        assertEquals(listOf<BankDetailEvent>(BankDetailEvent.Closed), f.events)
        assertNull(f.holder.addPrefill())
    }

    @Test
    fun aStoreFailureBecomesAMessageNotACrash() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        val taxi = store.save("Альфа", december)
        val f = fixture(store, store.bankId("Альфа"))

        driver.failing = true
        f.holder.deleteRule(taxi)
        runCurrent()
        assertEquals(UiMessage.StorageFailure, f.state.message)
        f.holder.messageShown()

        f.holder.startRename()
        f.holder.onRenameTextChange("Альфа Банк")
        f.holder.confirmRename()
        runCurrent()
        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertEquals(RenameDialogState("Альфа Банк"), f.state.rename, "the dialog stays open for another try")

        driver.failing = false
        f.holder.confirmRename()
        runCurrent()
        assertNull(f.state.rename)
        assertEquals("Альфа Банк", f.state.bank?.name)
    }

    @Test
    fun startsOnTheNextMonthPassedIn() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        store.save("Альфа", january, "fuel")
        val f = fixture(store, store.bankId("Альфа"), month = january)

        assertEquals(january, f.state.month)
        assertEquals(MonthChoice.NEXT, f.state.monthChoice)
        assertTrue(f.state.loaded)
        assertEquals(listOf(CategoryDictionary.byId("fuel")!!.displayName), f.state.titles())
    }

    @Test
    fun aMonthPassedInThatIsNotWritableStartsOnTheCurrentMonth() = runTest {
        val store = testStore()
        store.save("Альфа", december, "taxi")
        val alfa = store.bankId("Альфа")

        // A past month, a month too far ahead, and the next month without this bank's rules.
        for (month in listOf(YearMonth(2026, 11), YearMonth(2027, 2), january)) {
            val f = fixture(store, alfa, month = month)
            assertEquals(december, f.state.month, "started with $month")
            assertEquals(MonthChoice.CURRENT, f.state.monthChoice)
        }
    }

    @Test
    fun failedReadsReportOnceAndShowTheBankAgainAfterTheBackoff() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        store.save("Альфа", december, "taxi")
        store.save("Альфа", january, "fuel")
        val alfa = store.bankId("Альфа")
        driver.failing = true
        val f = fixture(store, alfa)
        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertNull(f.state.bank)
        f.holder.messageShown()

        advanceTimeBy(1_000 + 2_000 + 1)
        runCurrent()
        assertNull(f.state.message, "one message per failure streak")

        driver.failing = false
        advanceTimeBy(4_000)
        runCurrent()
        assertNull(f.state.message)
        assertEquals("Альфа", f.state.bank?.name)
        assertTrue(f.state.loaded)
        assertTrue(f.state.nextMonthAvailable)
        assertEquals(listOf(CategoryDictionary.byId("taxi")!!.displayName), f.state.titles())
    }

    @Test
    fun aFailedFirstMonthsReadKeepsTheNextMonthPassedIn() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        store.save("Альфа", december, "taxi")
        store.save("Альфа", january, "fuel")
        val alfa = store.bankId("Альфа")
        driver.failing = true
        val f = fixture(store, alfa, month = january)
        assertEquals(december, f.state.month, "the months are unknown, so the current month is shown")
        f.holder.messageShown()

        driver.failing = false
        advanceTimeBy(1_000 + 1)
        runCurrent()
        assertEquals(january, f.state.month, "the next month passed in is shown once its rules are read")
        assertEquals(MonthChoice.NEXT, f.state.monthChoice)
        assertTrue(f.state.loaded)
        assertEquals(listOf(CategoryDictionary.byId("fuel")!!.displayName), f.state.titles())
    }
}
