@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.editor

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.RuleSource
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.StoredRule
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.overview.MonthChoice
import ws.karmanov.mycashback.ui.testing.CountingDriver
import ws.karmanov.mycashback.ui.testing.FailingDriver
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.HeldDispatcher
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RuleEditorHolderTest {
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)
    private val taxi = CategoryDictionary.byId("taxi")!!
    private val restaurants = CategoryDictionary.byId("restaurants")!!

    private suspend fun CashbackStore.saveRule(
        bank: String,
        month: YearMonth,
        current: YearMonth = december,
        category: CategoryChoice = CategoryChoice.Known("taxi"),
        percent: String = "5",
        upTo: Boolean = false,
    ): RuleId {
        val result = saveManualRule(bank, month, current, category, Percent.parse(percent)!!, upTo)
        return assertIs<StoreResult.Ok<RuleId>>(result).value
    }

    private suspend fun CashbackStore.stored(id: RuleId): StoredRule = assertIs<StoreResult.Ok<StoredRule>>(rule(id)).value

    private suspend fun CashbackStore.assertGone(id: RuleId) {
        assertEquals(StoreError.RuleNotFound(id), assertIs<StoreResult.Err>(rule(id)).error)
    }

    /** Every readable rule of [bank] for [month]. */
    private suspend fun CashbackStore.rulesOf(bank: String, month: YearMonth): List<StoredRule> {
        val id = banks().first().firstOrNull { it.name == bank }?.id ?: return emptyList()
        return bankRules(id, month).first()
    }

    private class Fixture(
        val store: CashbackStore,
        val clock: FakeClock,
        val session: AppSession,
        val holder: RuleEditorHolder,
        val events: List<RuleEditorEvent>,
    ) {
        val state: RuleEditorState get() = holder.state.value
    }

    /** An editor on [store] at [date], after the session's start-up cleanup. */
    private fun TestScope.editor(
        store: CashbackStore,
        date: LocalDate = LocalDate(2026, 12, 10),
        ruleId: RuleId? = null,
        bank: String? = null,
        month: YearMonth? = null,
    ): Fixture {
        val clock = FakeClock(date)
        val session = AppSession(store, clock, backgroundScope)
        session.onForeground()
        runCurrent()
        val holder = RuleEditorHolder(store, session, backgroundScope, ruleId, bank, month)
        val events = mutableListOf<RuleEditorEvent>()
        backgroundScope.launch { holder.events.toList(events) }
        runCurrent()
        return Fixture(store, clock, session, holder, events)
    }

    private fun TestScope.fill(f: Fixture, bank: String = "Альфа", percent: String = "5") {
        f.holder.onBankChange(bank)
        f.holder.pickCategory(taxi)
        f.holder.onPercentChange(percent)
        runCurrent()
    }

    private fun TestScope.moveTo(f: Fixture, date: LocalDate) {
        f.clock.date = date
        f.session.onForeground()
        runCurrent()
    }

    // --- New rule ---

    @Test
    fun aNewRuleIsSavedAsAManualRule() = runTest {
        val store = testStore()
        val f = editor(store)
        assertEquals(RuleEditorMode.New, f.state.mode)
        assertFalse(f.state.loading)
        assertFalse(f.state.canSave)

        fill(f, percent = "1,5")
        f.holder.setUpTo(true)
        runCurrent()
        assertTrue(f.state.canSave)
        assertEquals(december, f.state.month.selected)

        f.holder.save()
        runCurrent()

        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        val rule = store.rulesOf("Альфа", december).single()
        assertEquals("taxi", rule.categoryId)
        assertEquals("1.5", rule.percent.value)
        assertTrue(rule.upTo)
        assertEquals(RuleSource.MANUAL, rule.source)
        assertNull(rule.recognizedName)
    }

    @Test
    fun aPrefilledBankAndMonthAreShownAndTheMonthCountsAsPickedByHand() = runTest {
        val store = testStore()
        // On the 22nd a bank with current-month rules defaults to the next month; the prefill wins.
        store.saveRule("Альфа", december)
        val f = editor(store, date = LocalDate(2026, 12, 22), bank = "Альфа", month = december)

        assertEquals("Альфа", f.state.bank.text)
        assertEquals(december, f.state.month.selected)
        assertTrue(f.state.month.pickedByHand)
        assertFalse(f.state.dirty)

        // Typing a free-text category saves through the same resolution as the picker.
        f.holder.onCategoryTextChange("Мой магазин")
        f.holder.onPercentChange("3")
        runCurrent()
        assertTrue(f.state.category.offersNew)
        f.holder.save()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        val saved = store.rulesOf("Альфа", december).single { it.categoryId == null }
        assertEquals("Мой магазин", saved.displayName)
    }

    // --- Edit: preload ---

    @Test
    fun anEditPreloadsEveryFieldWithoutApplyingTheMonthDefault() = runTest {
        val store = testStore()
        // On the 22nd the default for a bank with current-month rules would be the next month.
        val id = store.saveRule("Альфа", december, percent = "1.5", upTo = true)
        val f = editor(store, date = LocalDate(2026, 12, 22), ruleId = id)

        assertEquals(RuleEditorMode.Edit(id), f.state.mode)
        assertFalse(f.state.loading)
        assertEquals("Альфа", f.state.bank.text)
        assertEquals(december, f.state.month.selected)
        assertTrue(f.state.month.pickedByHand)
        assertEquals(taxi, f.state.category.category)
        assertEquals(taxi.displayName, f.state.category.text)
        assertEquals("1,5", f.state.percent.text)
        assertTrue(f.state.upTo)
        assertFalse(f.state.dirty)
        assertNull(f.state.replaces, "the edited rule is not a replacement")
        assertTrue(f.state.canSave)
    }

    @Test
    fun anEditOfAnUnknownCategoryPreloadsItsName() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", january, category = CategoryChoice.FreeText("Мой магазин"))
        val f = editor(store, ruleId = id)

        assertEquals(january, f.state.month.selected)
        assertEquals("Мой магазин", f.state.category.text)
        assertNull(f.state.category.category)
        assertFalse(f.state.dirty)
    }

    @Test
    fun anEditOfAMissingRuleOffersSaveAsNew() = runTest {
        val store = testStore()
        val f = editor(store, ruleId = RuleId(42))

        assertFalse(f.state.loading)
        assertTrue(f.state.originalGone)
        assertEquals(UiMessage.RuleNotFound, f.state.message)
        assertFalse(f.state.canSave)
    }

    // --- Edit: save ---

    @Test
    fun anEditThatChangesTheBankReplacesTheRule() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", december)
        store.saveRule("Тинькофф", december, category = CategoryChoice.Known("restaurants"))
        val f = editor(store, ruleId = id)

        f.holder.onBankChange("Тинькофф")
        runCurrent()
        assertTrue(f.state.dirty)
        f.holder.save()
        runCurrent()

        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        store.assertGone(id)
        assertEquals(emptyList(), store.rulesOf("Альфа", december))
        assertEquals(setOf("taxi", "restaurants"), store.rulesOf("Тинькофф", december).map { it.categoryId }.toSet())
    }

    @Test
    fun anEditThatChangesTheMonthMovesTheRule() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", december, percent = "5")
        val f = editor(store, ruleId = id)

        f.holder.pickMonth(MonthChoice.NEXT)
        f.holder.onPercentChange("7")
        runCurrent()
        f.holder.save()
        runCurrent()

        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals(emptyList(), store.rulesOf("Альфа", december))
        val moved = store.rulesOf("Альфа", january).single()
        assertEquals("taxi", moved.categoryId)
        assertEquals("7", moved.percent.value)
    }

    @Test
    fun anEditThatChangesTheCategoryReplacesTheRule() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", december)
        val f = editor(store, ruleId = id)

        f.holder.pickCategory(restaurants)
        runCurrent()
        f.holder.save()
        runCurrent()

        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        store.assertGone(id)
        assertEquals(listOf("restaurants"), store.rulesOf("Альфа", december).map { it.categoryId })
    }

    // --- Replacement notice ---

    @Test
    fun aNewRuleShowsTheRuleItWouldReplace() = runTest {
        val store = testStore()
        val existing = store.saveRule("Альфа", december)
        val f = editor(store)

        f.holder.onBankChange("альфа")
        f.holder.pickCategory(taxi)
        runCurrent()
        assertEquals(existing, f.state.replaces?.id)

        f.holder.pickCategory(restaurants)
        runCurrent()
        assertNull(f.state.replaces)

        // Free text that resolves to the same category finds it too.
        f.holder.onCategoryTextChange("такси")
        runCurrent()
        assertEquals(existing, f.state.replaces?.id)

        f.holder.pickMonth(MonthChoice.NEXT)
        runCurrent()
        assertNull(f.state.replaces)
    }

    @Test
    fun anEditShowsTheOtherRuleItWouldReplace() = runTest {
        val store = testStore()
        val edited = store.saveRule("Альфа", december, percent = "5")
        val other = store.saveRule("Альфа", december, category = CategoryChoice.Known("restaurants"), percent = "3")
        val f = editor(store, ruleId = edited)
        assertNull(f.state.replaces)

        f.holder.pickCategory(restaurants)
        runCurrent()
        val notice = assertNotNull(f.state.replaces)
        assertEquals(other, notice.id)
        assertEquals("3", notice.percent.value)

        f.holder.save()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        val remaining = store.rulesOf("Альфа", december).single()
        assertEquals("restaurants", remaining.categoryId)
        assertEquals("5", remaining.percent.value)
    }

    // --- Validation and errors ---

    @Test
    fun invalidInputBlocksSaving() = runTest {
        val store = testStore()
        val f = editor(store)
        fill(f)
        assertTrue(f.state.canSave)

        f.holder.onBankChange("   ")
        runCurrent()
        assertFalse(f.state.canSave)
        f.holder.onBankChange("Альфа")

        f.holder.onCategoryTextChange(" , ")
        runCurrent()
        assertNull(f.state.category.choice)
        assertFalse(f.state.canSave)
        f.holder.pickCategory(taxi)

        for (bad in listOf("", "abc", "0", "100,5")) {
            f.holder.onPercentChange(bad)
            runCurrent()
            assertFalse(f.state.canSave, "percent '$bad'")
            f.holder.save()
            runCurrent()
        }
        assertNotNull(f.state.percent.shownError)
        assertEquals(emptyList(), f.events)
        assertEquals(emptyList(), store.rulesOf("Альфа", december))
    }

    @Test
    fun everySaveBlockerIsRevealedOnATap() = runTest {
        val f = editor(testStore())
        // Nothing is shown before a tap.
        assertFalse(f.state.canSave)
        assertFalse(f.state.showErrors)
        assertFalse(f.state.bankError)
        assertFalse(f.state.categoryError)
        assertNull(f.state.percent.shownError)

        // The tap saves nothing, reveals every blocker, and the button (enabled while not saving)
        // stays enabled.
        f.holder.save()
        runCurrent()
        assertFalse(f.state.saving)
        assertTrue(f.state.showErrors)
        assertTrue(f.state.bankError)
        assertTrue(f.state.categoryError)
        assertEquals(PercentError.EMPTY, f.state.percent.shownError)
        assertFalse(f.state.monthError)
        assertEquals(emptyList(), f.events)

        // Each error goes away as its blocker is fixed; the others stay.
        f.holder.onBankChange("Альфа")
        runCurrent()
        assertFalse(f.state.bankError)
        assertTrue(f.state.categoryError)
        f.holder.pickCategory(taxi)
        runCurrent()
        assertFalse(f.state.categoryError)
        f.holder.onPercentChange("150")
        runCurrent()
        assertEquals(PercentError.OUT_OF_RANGE, f.state.percent.shownError)
        f.holder.save()
        runCurrent()
        assertEquals(emptyList(), f.events)

        f.holder.onPercentChange("5")
        runCurrent()
        f.holder.save()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
    }

    @Test
    fun saveRevealsTheErrorOfAnUntouchedPercentField() = runTest {
        val f = editor(testStore())
        f.holder.onBankChange("Альфа")
        f.holder.pickCategory(taxi)
        runCurrent()
        assertNull(f.state.percent.shownError)

        f.holder.save()
        runCurrent()
        assertEquals(PercentError.EMPTY, f.state.percent.shownError)
        assertEquals(emptyList(), f.events)
    }

    @Test
    fun aStoreErrorIsShownAsAMessage() = runTest {
        val store = testStore()
        val f = editor(store, date = LocalDate(2026, 12, 31))
        fill(f)
        f.holder.pickMonth(MonthChoice.CURRENT)
        assertTrue(f.state.canSave)

        // The month moves between the tap and the write: the store refuses December.
        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        f.holder.save()
        runCurrent()

        assertEquals(UiMessage.MonthNotWritable, f.state.message)
        assertFalse(f.state.saving)
        assertEquals(emptyList(), f.events)

        f.holder.messageShown()
        runCurrent()
        assertNull(f.state.message)
    }

    @Test
    fun aStorageFailureIsShownAsAMessageNotACrash() = runTest {
        val driver = FailingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver })
        val f = editor(store)
        fill(f)

        driver.failing = true
        f.holder.save()
        runCurrent()

        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertFalse(f.state.saving)
        assertEquals(emptyList(), f.events)
        // The input is kept for another try.
        assertEquals("Альфа", f.state.bank.text)
        assertTrue(f.state.canSave)
    }

    @Test
    fun anEditOfARuleDeletedElsewhereOffersSaveAsNewOnSave() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", december)
        val f = editor(store, ruleId = id)
        f.holder.onPercentChange("8")
        runCurrent()

        store.deleteRule(id)
        f.holder.save()
        runCurrent()

        assertTrue(f.state.originalGone)
        assertNull(f.state.message)
        assertFalse(f.state.canSave)
        assertEquals(emptyList(), f.events)

        f.holder.saveAsNew()
        runCurrent()
        assertEquals(RuleEditorMode.New, f.state.mode)
        assertEquals("8", f.state.percent.text)
        f.holder.save()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals("8", store.rulesOf("Альфа", december).single().percent.value)
    }

    @Test
    fun theSavedOutcomeIsKeptForALaterCollectorAndASecondSaveDoesNothing() = runTest {
        // An import delivered during the save covers the editor, so the navigation collects the
        // outcome only once the editor is back on top: it must still be there, and the new rule must
        // not be added a second time.
        val store = testStore()
        val f = editor(store)
        fill(f)
        f.holder.save()
        runCurrent()

        assertEquals(RuleEditorEvent.Saved, f.holder.events.first())
        f.holder.pickCategory(restaurants)
        f.holder.save()
        f.holder.requestLeave()
        runCurrent()

        assertFalse(f.state.saving)
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals(listOf("taxi"), store.rulesOf("Альфа", december).map { it.categoryId })
    }

    // --- Leaving ---

    @Test
    fun leavingWithoutChangesIsImmediate() = runTest {
        val f = editor(testStore())
        assertFalse(f.state.dirty)
        f.holder.requestLeave()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Leave), f.events)
        assertFalse(f.state.confirmLeave)
    }

    @Test
    fun leavingWithChangesAsksFirst() = runTest {
        val f = editor(testStore())
        f.holder.onPercentChange("5")
        runCurrent()
        assertTrue(f.state.dirty)

        f.holder.requestLeave()
        runCurrent()
        assertTrue(f.state.confirmLeave)
        assertEquals(emptyList(), f.events)

        f.holder.cancelLeave()
        runCurrent()
        assertFalse(f.state.confirmLeave)
        assertEquals("5", f.state.percent.text)
        assertEquals(emptyList(), f.events)

        f.holder.requestLeave()
        f.holder.confirmLeave()
        runCurrent()
        assertFalse(f.state.confirmLeave)
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Leave), f.events)
    }

    @Test
    fun leavingIsIgnoredWhileASaveRuns() = runTest {
        // The write may already be committing: a "discard" must not close the editor as if nothing
        // was saved. The save's own outcome decides the screen.
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val f = editor(store)
        fill(f)

        dispatcher.hold()
        f.holder.save()
        runCurrent()
        assertTrue(f.state.saving)

        f.holder.requestLeave()
        runCurrent()
        assertFalse(f.state.confirmLeave)
        f.holder.confirmLeave()
        runCurrent()
        assertEquals(emptyList(), f.events)

        dispatcher.release()
        runCurrent()
        assertFalse(f.state.saving)
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals(listOf("taxi"), store.rulesOf("Альфа", december).map { it.categoryId })
    }

    @Test
    fun aSecondSaveWhileTheFirstWriteIsHeldWritesNothing() = runTest {
        // A fast double tap on "save": the second tap arrives while the first write waits for the
        // database. Exactly one write and one Saved, also for a tap after the save finished.
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val driver = CountingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver }, dispatcher = dispatcher)
        val f = editor(store)
        fill(f)
        driver.ruleInserts = 0

        dispatcher.hold()
        f.holder.save()
        runCurrent()
        assertTrue(f.state.saving)
        f.holder.save()
        runCurrent()
        assertEquals(0, driver.ruleInserts)

        dispatcher.release()
        runCurrent()
        f.holder.save()
        runCurrent()

        assertEquals(1, driver.ruleInserts)
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals(listOf("taxi"), store.rulesOf("Альфа", december).map { it.categoryId })
    }

    @Test
    fun inputIsIgnoredWhileASaveRuns() = runTest {
        // The save writes the values taken when it started and closes the editor on success: a
        // change made meanwhile would be silently lost, so it must not be accepted at all.
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val f = editor(store)
        fill(f)

        dispatcher.hold()
        f.holder.save()
        runCurrent()
        assertTrue(f.state.saving)
        val before = f.state

        f.holder.onBankChange("Сбер")
        f.holder.pickMonth(MonthChoice.NEXT)
        f.holder.onCategoryTextChange("Рест")
        f.holder.pickCategory(restaurants)
        f.holder.onPercentChange("9")
        f.holder.setUpTo(true)
        f.holder.saveAsNew()
        runCurrent()
        assertEquals(before, f.state)

        dispatcher.release()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals("5", store.rulesOf("Альфа", december).single().percent.value)
        assertTrue(store.rulesOf("Сбер", january).isEmpty())
    }

    @Test
    fun anEditIsDirtyOnlyWhileItDiffersFromThePreloadedValues() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", december, percent = "5")
        val f = editor(store, ruleId = id)
        assertFalse(f.state.dirty)

        f.holder.onPercentChange("6")
        runCurrent()
        assertTrue(f.state.dirty)
        f.holder.onPercentChange("5")
        runCurrent()
        assertFalse(f.state.dirty)

        f.holder.pickMonth(MonthChoice.NEXT)
        runCurrent()
        assertTrue(f.state.dirty)
        f.holder.pickMonth(MonthChoice.CURRENT)
        runCurrent()
        assertFalse(f.state.dirty)

        f.holder.setUpTo(true)
        runCurrent()
        assertTrue(f.state.dirty)
        f.holder.setUpTo(false)

        f.holder.requestLeave()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Leave), f.events)
    }

    // --- Drafts across a month change ---

    @Test
    fun anExpiredMonthAcrossAYearBoundaryKeepsTheInputAndBlocksSavingUntilAPick() = runTest {
        val store = testStore()
        val f = editor(store, date = LocalDate(2026, 12, 31))
        fill(f, percent = "4")
        f.holder.pickMonth(MonthChoice.CURRENT)
        runCurrent()
        assertEquals(december, f.state.month.selected)

        moveTo(f, LocalDate(2027, 1, 1))

        assertTrue(f.state.month.monthExpired)
        assertNull(f.state.month.selected)
        assertEquals("Альфа", f.state.bank.text)
        assertEquals(taxi, f.state.category.category)
        assertEquals("4", f.state.percent.text)
        assertFalse(f.state.canSave)
        f.holder.save()
        runCurrent()
        assertEquals(emptyList(), f.events)
        // The expired month keeps its own message rather than "pick a month".
        assertTrue(f.state.showErrors)
        assertFalse(f.state.monthError)

        f.holder.pickMonth(MonthChoice.CURRENT)
        runCurrent()
        assertEquals(january, f.state.month.selected)
        assertTrue(f.state.canSave)
        f.holder.save()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        assertEquals("4", store.rulesOf("Альфа", january).single().percent.value)
    }

    @Test
    fun aStillWritableMonthIsKeptAcrossAYearBoundary() = runTest {
        val store = testStore()
        val f = editor(store, date = LocalDate(2026, 12, 31))
        fill(f)
        f.holder.pickMonth(MonthChoice.NEXT)
        runCurrent()

        moveTo(f, LocalDate(2027, 1, 1))

        assertFalse(f.state.month.monthExpired)
        assertEquals(january, f.state.month.selected)
        assertEquals(MonthChoice.CURRENT, f.state.month.selectedChoice)
        assertTrue(f.state.canSave)
    }

    @Test
    fun anEditedRuleDeletedByCleanupOffersSaveAsNewWithTheInputKept() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", december, percent = "5")
        val f = editor(store, date = LocalDate(2026, 12, 31), ruleId = id)
        f.holder.onPercentChange("6")
        runCurrent()

        moveTo(f, LocalDate(2027, 1, 1))

        store.assertGone(id)
        assertTrue(f.state.originalGone, "offered without a save attempt")
        assertTrue(f.state.month.monthExpired)
        assertFalse(f.state.canSave)

        f.holder.saveAsNew()
        runCurrent()
        assertEquals(RuleEditorMode.New, f.state.mode)
        assertFalse(f.state.originalGone)
        assertEquals("Альфа", f.state.bank.text)
        assertEquals(taxi, f.state.category.category)
        assertEquals("6", f.state.percent.text)
        assertFalse(f.state.canSave, "the expired month must still be picked")

        f.holder.pickMonth(MonthChoice.CURRENT)
        f.holder.save()
        runCurrent()
        assertEquals(listOf<RuleEditorEvent>(RuleEditorEvent.Saved), f.events)
        val saved = store.rulesOf("Альфа", january).single()
        assertEquals("6", saved.percent.value)
        assertEquals(RuleSource.MANUAL, saved.source)
    }

    @Test
    fun theReCheckWaitsForTheCleanupOfTheNewMonth() = runTest {
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val id = store.saveRule("Альфа", december)
        val f = editor(store, date = LocalDate(2026, 12, 31), ruleId = id)
        assertEquals(december, f.session.cleanedMonth.value)
        assertEquals("Альфа", f.state.bank.text)

        dispatcher.hold()
        moveTo(f, LocalDate(2027, 1, 1))
        assertEquals(1, dispatcher.heldCount, "only the deletion waits; no re-check read was queued behind it")
        assertEquals(january, f.session.currentMonth.value)
        assertEquals(december, f.session.cleanedMonth.value)

        assertTrue(f.state.month.monthExpired)
        assertFalse(f.state.originalGone)
        assertEquals(0, f.holder.originalFoundOnRecheck, "no re-check ran before the deletion")

        dispatcher.release()
        runCurrent()

        assertEquals(january, f.session.cleanedMonth.value)
        assertTrue(f.state.originalGone)
        assertEquals(0, f.holder.originalFoundOnRecheck)
        assertEquals(RuleEditorMode.Edit(id), f.state.mode, "no save was attempted")
        assertNull(f.state.message)
        assertEquals(emptyList(), f.events)
        store.assertGone(id)
        assertEquals(emptyList(), store.rulesOf("Альфа", january))
        assertEquals(emptyList(), store.rulesOf("Альфа", december))
    }

    @Test
    fun aReCheckThatFindsTheRuleKeepsTheEdit() = runTest {
        val store = testStore()
        val id = store.saveRule("Альфа", january, current = december)
        val f = editor(store, date = LocalDate(2026, 12, 31), ruleId = id)

        moveTo(f, LocalDate(2027, 1, 1))

        assertEquals(1, f.holder.originalFoundOnRecheck)
        assertFalse(f.state.originalGone)
        assertFalse(f.state.month.monthExpired)
        assertTrue(f.state.canSave)
    }

    @Test
    fun bankSuggestionsComeBackAfterAFailedRead() = runTest {
        val driver = FailingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver })
        store.saveRule("Альфа-Банк", december)
        driver.failing = true
        val f = editor(store)
        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertEquals(emptyList(), f.state.bank.suggestions)
        f.holder.messageShown()
        runCurrent()

        driver.failing = false
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("Альфа-Банк"), f.state.bank.suggestions.map { it.name })
    }
}
