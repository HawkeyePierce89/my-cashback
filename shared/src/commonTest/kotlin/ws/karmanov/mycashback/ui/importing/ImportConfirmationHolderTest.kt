@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.importing.ImportedEntry
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryCatalog
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.CategoryResolution
import ws.karmanov.mycashback.data.ConfirmedEntry
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.RuleSource
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.StoredRule
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.editor.PercentError
import ws.karmanov.mycashback.ui.overview.MonthChoice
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

class ImportConfirmationHolderTest {
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)
    private val taxi = CategoryDictionary.byId("taxi")!!
    private val restaurants = CategoryDictionary.byId("restaurants")!!

    /** The dictionary category the misread "Медицинскне клиники" is matched to tolerantly. */
    private val medicine = assertIs<CategoryResolution.Known>(CategoryCatalog.resolve("Медицинскне клиники")).category

    /** An entry as [ws.karmanov.mycashback.core.importing.CashbackImport] would give for the OCR text [name]. */
    private fun entry(name: String, percent: String = "5", selected: Boolean = true, upTo: Boolean = false): ImportedEntry {
        val (categoryId, displayName, match) = when (val r = CategoryCatalog.resolve(name)) {
            is CategoryResolution.Known -> Triple(r.category.id, r.category.displayName, r.match)
            is CategoryResolution.New -> Triple(null, r.displayName, MatchKind.UNKNOWN)
            CategoryResolution.Empty -> error("empty name")
        }
        return ImportedEntry(
            categoryId = categoryId,
            displayName = displayName,
            recognizedName = name,
            key = name.lowercase(),
            percent = Percent.parse(percent)!!,
            upTo = upTo,
            selected = selected,
            baseRate = categoryId == CategoryDictionary.BASE_RATE_ID,
            match = match,
        )
    }

    /** Exact, tolerant, unknown and unselected. */
    private val sample: List<ImportedEntry>
        get() = listOf(
            entry("Такси", "5"),
            entry("Медицинскне клиники", "3"),
            entry("Лунные прогулки", "7", upTo = true),
            entry("Кафе и рестораны", "10", selected = false),
        )

    private class Fixture(
        val store: CashbackStore,
        val clock: FakeClock,
        val session: AppSession,
        val pending: PendingImports,
        val importId: Long,
        val holder: ImportConfirmationHolder,
        val events: List<ImportConfirmationEvent>,
    ) {
        val state: ImportConfirmationState get() = holder.state.value
        val rows: List<ImportRow> get() = state.rows
    }

    /** A confirmation of [entries] on [store] at [date], after the session's start-up cleanup. */
    private fun TestScope.confirmation(
        store: CashbackStore,
        entries: List<ImportedEntry>? = sample,
        date: LocalDate = LocalDate(2026, 12, 10),
        bankName: String? = null,
        month: YearMonth? = null,
    ): Fixture {
        val clock = FakeClock(date)
        val session = AppSession(store, clock, backgroundScope)
        session.onForeground()
        runCurrent()
        val pending = PendingImports()
        val importId = if (entries == null) 42L else pending.put(entries)
        val holder = ImportConfirmationHolder(store, session, backgroundScope, pending, importId, bankName, month)
        val events = mutableListOf<ImportConfirmationEvent>()
        backgroundScope.launch { holder.events.toList(events) }
        runCurrent()
        return Fixture(store, clock, session, pending, importId, holder, events)
    }

    private suspend fun CashbackStore.rulesOf(bank: String, month: YearMonth): List<StoredRule> {
        val id = banks().first().firstOrNull { it.name == bank }?.id ?: return emptyList()
        return bankRules(id, month).first()
    }

    private suspend fun CashbackStore.saveRule(bank: String, month: YearMonth, current: YearMonth = december): RuleId {
        val result = saveManualRule(bank, month, current, CategoryChoice.Known("taxi"), Percent.parse("5")!!, upTo = false)
        return assertIs<StoreResult.Ok<RuleId>>(result).value
    }

    // --- Rows ---

    @Test
    fun rowsStartFromTheRecognisedEntries() = runTest {
        val f = confirmation(testStore())

        assertEquals(listOf(true, true, true, false), f.rows.map { it.checked })
        assertEquals(f.rows.size, f.rows.map { it.id }.toSet().size)
        assertEquals(sample.map { it.recognizedName }, f.rows.map { it.recognizedName })
        assertEquals(listOf(RowMarker.NONE, RowMarker.CHECK, RowMarker.NEW, RowMarker.NONE), f.rows.map { it.marker })
        assertEquals(taxi, f.rows[0].category.category)
        assertEquals(medicine, f.rows[1].category.category)
        assertEquals("7", f.rows[2].percent.text)
        assertTrue(f.rows[2].upTo)
        assertFalse(f.state.dirty)
        assertFalse(f.state.importMissing)
        // The bank is still empty.
        assertFalse(f.state.canSave)
        assertEquals(december, f.state.month.selected)
    }

    @Test
    fun toConfirmedEntryKeepsTheRecognition() {
        val known = entry("Медицинскне клиники").toConfirmedEntry()
        assertEquals(CategoryChoice.Known(medicine.id), known.category)
        assertEquals("Медицинскне клиники", known.recognizedName)

        val unknown = entry("Лунные прогулки", "7", upTo = true).toConfirmedEntry()
        assertEquals(
            ConfirmedEntry(CategoryChoice.FreeText("Лунные прогулки"), "Лунные прогулки", Percent.parse("7")!!, upTo = true),
            unknown,
        )
    }

    @Test
    fun rowsAreToggledEditedRemovedAndAdded() = runTest {
        val f = confirmation(testStore())
        val (exact, tolerant, unknown, unselected) = f.rows.map { it.id }

        f.holder.toggleRow(unselected)
        f.holder.toggleRow(exact)
        runCurrent()
        assertEquals(listOf(false, true, true, true), f.rows.map { it.checked })
        assertTrue(f.state.dirty)

        // Picking the tolerant row's category explicitly clears the "check" marker.
        f.holder.pickRowCategory(tolerant, f.rows[1].category.category!!)
        // Retyping the unknown row: a known name loses the "new" marker, the recognised name stays.
        f.holder.onRowCategoryTextChange(unknown, "кафе")
        f.holder.onRowPercentChange(unknown, "1,5")
        f.holder.setRowUpTo(unknown, false)
        runCurrent()
        assertEquals(RowMarker.NONE, f.rows[1].marker)
        assertEquals(restaurants, f.rows[2].category.category)
        assertEquals(RowMarker.NONE, f.rows[2].marker)
        assertEquals("Лунные прогулки", f.rows[2].recognizedName)
        assertEquals(Percent.parse("1.5"), f.rows[2].percent.percent)
        assertFalse(f.rows[2].upTo)

        // A tolerant match typed by hand is marked for checking again.
        f.holder.onRowCategoryTextChange(tolerant, "Медицинскне клиники")
        runCurrent()
        assertEquals(RowMarker.CHECK, f.rows[1].marker)

        f.holder.removeRow(exact)
        runCurrent()
        assertEquals(listOf(tolerant, unknown, unselected), f.rows.map { it.id })

        val added = checkNotNull(f.holder.addRow())
        runCurrent()
        val row = f.rows.last()
        assertEquals(added, row.id)
        assertTrue(added !in listOf(exact, tolerant, unknown, unselected))
        assertNull(row.recognizedName)
        assertTrue(row.checked)
        assertFalse(row.isValid)
        assertEquals(RowMarker.NONE, row.marker)

        f.holder.onRowCategoryTextChange(added, "Лунные походы")
        runCurrent()
        assertEquals(RowMarker.NEW, f.rows.last().marker)
    }

    @Test
    fun addingAndRemovingARowLeavesTheImportUnchanged() = runTest {
        val f = confirmation(testStore())
        val added = checkNotNull(f.holder.addRow())
        runCurrent()
        assertTrue(f.state.dirty)

        f.holder.removeRow(added)
        runCurrent()
        assertFalse(f.state.dirty)
    }

    // --- Bank, month and the replace warning ---

    @Test
    fun replacingExistingRulesIsWarnedAbout() = runTest {
        val store = testStore()
        store.saveRule("Альфа", december)
        val f = confirmation(store)
        assertFalse(f.state.replacesExisting)

        f.holder.onBankChange("альфа")
        runCurrent()
        assertTrue(f.state.replacesExisting)

        f.holder.pickMonth(MonthChoice.NEXT)
        runCurrent()
        assertFalse(f.state.replacesExisting)

        f.holder.pickMonth(MonthChoice.CURRENT)
        f.holder.onBankChange("Бета")
        runCurrent()
        assertFalse(f.state.replacesExisting)
    }

    @Test
    fun aPrefilledBankAndMonthAreKeptAndNotDirty() = runTest {
        val store = testStore()
        // Dec 22 and the bank has December rules, so the default would be January; the prefill wins.
        store.saveRule("Т-Банк", december)
        val f = confirmation(store, date = LocalDate(2026, 12, 22), bankName = "Т-Банк", month = december)

        assertEquals("Т-Банк", f.state.bank.text)
        assertEquals(december, f.state.month.selected)
        assertTrue(f.state.month.pickedByHand)
        assertFalse(f.state.dirty)
        assertTrue(f.state.replacesExisting)
        f.holder.requestLeave()
        runCurrent()
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Leave), f.events)
    }

    @Test
    fun theMonthDefaultFollowsTheBankLikeTheEditor() = runTest {
        val store = testStore()
        store.saveRule("Альфа", december)
        // Dec 22: ten days left, so a bank with current-month rules defaults to the next month.
        val f = confirmation(store, date = LocalDate(2026, 12, 22))
        assertEquals(december, f.state.month.selected)

        f.holder.onBankChange("Альфа")
        runCurrent()
        assertEquals(january, f.state.month.selected)
        // A default month is not a change by the user.
        f.holder.onBankChange("")
        runCurrent()
        assertFalse(f.state.dirty)
    }

    @Test
    fun savingIsBlockedUntilEverythingIsFilledIn() = runTest {
        val f = confirmation(testStore())
        assertFalse(f.state.canSave)

        f.holder.onBankChange("Альфа")
        runCurrent()
        assertTrue(f.state.canSave)

        // No row checked.
        f.rows.filter { it.checked }.forEach { f.holder.toggleRow(it.id) }
        runCurrent()
        assertFalse(f.state.canSave)

        // A checked row with an invalid percent.
        val added = checkNotNull(f.holder.addRow())
        f.holder.pickRowCategory(added, taxi)
        runCurrent()
        assertFalse(f.state.canSave)
        f.holder.save()
        runCurrent()
        assertEquals(PercentError.EMPTY, f.rows.last().percent.shownError)
        assertTrue(f.store.banks().first().isEmpty())

        f.holder.onRowPercentChange(added, "5")
        runCurrent()
        assertTrue(f.state.canSave)

        f.holder.onBankChange("  ")
        runCurrent()
        assertFalse(f.state.canSave)
    }

    // --- Save ---

    @Test
    fun saveStoresOnlyTheCheckedRows() = runTest {
        val store = testStore()
        val f = confirmation(store)
        val (exact, _, unknown, _) = f.rows.map { it.id }
        f.holder.onBankChange("Альфа")
        f.holder.toggleRow(exact)
        f.holder.onRowCategoryTextChange(unknown, "Лунные походы")
        val added = checkNotNull(f.holder.addRow())
        f.holder.pickRowCategory(added, restaurants)
        f.holder.onRowPercentChange(added, "2")
        runCurrent()

        f.holder.save()
        runCurrent()

        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(december)), f.events)
        assertNull(f.pending[f.importId])
        val rules = store.rulesOf("Альфа", december)
        assertEquals(setOf(medicine.displayName, "Лунные походы", restaurants.displayName), rules.map { it.displayName }.toSet())
        assertTrue(rules.all { it.source == RuleSource.IMPORT })

        val clinic = rules.single { it.displayName == medicine.displayName }
        assertEquals("Медицинскне клиники", clinic.recognizedName)
        assertEquals(Percent.parse("3"), clinic.percent)

        // The edited unknown category: the identity comes from the edited text, the OCR text is provenance.
        val edited = rules.single { it.displayName == "Лунные походы" }
        assertNull(edited.categoryId)
        assertEquals("Лунные прогулки", edited.recognizedName)
        assertTrue(edited.upTo)
        assertEquals(edited.id, store.ruleAt("Альфа", december, CategoryChoice.FreeText("Лунные походы"))?.id)
        assertNull(store.ruleAt("Альфа", december, CategoryChoice.FreeText("Лунные прогулки")))

        // The hand-added row has no recognised name.
        val hand = rules.single { it.categoryId == restaurants.id }
        assertNull(hand.recognizedName)
        assertEquals(Percent.parse("2"), hand.percent)
    }

    @Test
    fun saveCarriesTheChosenMonth() = runTest {
        val store = testStore()
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        f.holder.pickMonth(MonthChoice.NEXT)
        runCurrent()

        f.holder.save()
        runCurrent()

        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(january)), f.events)
        assertEquals(3, store.rulesOf("Альфа", january).size)
        assertTrue(store.rulesOf("Альфа", december).isEmpty())
    }

    @Test
    fun theSavedOutcomeIsKeptForALaterCollectorAndASecondSaveDoesNothing() = runTest {
        // An import delivered during the save covers this screen, so the navigation collects the
        // outcome only once the screen is back on top: it must still be there, and the draft must not
        // be saved again.
        val store = testStore()
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        runCurrent()
        f.holder.save()
        runCurrent()

        assertEquals(ImportConfirmationEvent.Saved(december), f.holder.events.first())
        f.holder.onRowPercentChange(f.rows[0].id, "6")
        f.holder.save()
        f.holder.requestLeave()
        runCurrent()

        assertFalse(f.state.saving)
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(december)), f.events)
        assertEquals(Percent.parse("5"), store.rulesOf("Альфа", december).single { it.categoryId == taxi.id }.percent)
    }

    @Test
    fun saveReplacesTheBanksRulesForTheMonth() = runTest {
        val store = testStore()
        store.saveManualRule("Альфа", december, december, CategoryChoice.FreeText("Лунные походы"), Percent.parse("9")!!, false)
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        runCurrent()
        assertTrue(f.state.replacesExisting)

        f.holder.save()
        runCurrent()

        val names = store.rulesOf("Альфа", december).map { it.displayName }.toSet()
        assertEquals(setOf(taxi.displayName, medicine.displayName, "Лунные прогулки"), names)
    }

    @Test
    fun aStorageFailureOnSaveIsAMessage() = runTest {
        val driver = FailingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver })
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        runCurrent()

        driver.failing = true
        f.holder.save()
        runCurrent()

        assertEquals(UiMessage.StorageFailure, f.state.message)
        assertFalse(f.state.saving)
        assertTrue(f.events.isEmpty())
        assertNotNull(f.pending[f.importId])

        f.holder.messageShown()
        runCurrent()
        assertNull(f.state.message)
    }

    @Test
    fun aMonthThatExpiresBetweenTheTapAndTheWriteIsAMessage() = runTest {
        val store = testStore()
        val f = confirmation(store, date = LocalDate(2026, 12, 31))
        f.holder.onBankChange("Альфа")
        f.holder.pickMonth(MonthChoice.CURRENT)
        runCurrent()
        assertTrue(f.state.canSave)

        // The month moves between the tap and the write: the store refuses December.
        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        f.holder.save()
        runCurrent()

        assertEquals(UiMessage.MonthNotWritable, f.state.message)
        assertFalse(f.state.saving)
        assertTrue(f.events.isEmpty())
        assertNotNull(f.pending[f.importId])
    }

    @Test
    fun anInvalidEntryIsNumberedAmongAllRows() = runTest {
        val f = confirmation(testStore())
        // Rows 0..2 are checked, row 3 is not; uncheck row 0 so the saved rows are 1 and 2.
        f.holder.toggleRow(f.rows[0].id)
        f.holder.toggleRow(f.rows[3].id)
        runCurrent()
        val rows = f.rows
        val checked = rows.filter { it.checked }
        assertEquals(listOf(rows[1], rows[2], rows[3]), checked)

        // The store's index 1 among the saved rows is row 2 of the screen.
        assertEquals(UiMessage.InvalidEntry(2), saveFailureMessage(StoreError.InvalidEntry(1), rows, checked))
        // An index the saved rows do not have falls back to the store's own number.
        assertEquals(UiMessage.InvalidEntry(7), saveFailureMessage(StoreError.InvalidEntry(7), rows, checked))
        // Other errors map as everywhere else.
        assertEquals(UiMessage.EmptyBankName, saveFailureMessage(StoreError.EmptyBankName, rows, checked))
    }

    // --- Leaving ---

    @Test
    fun anUnchangedConfirmationLeavesAtOnce() = runTest {
        val f = confirmation(testStore())

        f.holder.requestLeave()
        runCurrent()

        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Leave), f.events)
        assertFalse(f.state.confirmLeave)
        assertNull(f.pending[f.importId])
    }

    @Test
    fun aChangedConfirmationAsksBeforeLeaving() = runTest {
        val store = testStore()
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        f.holder.toggleRow(f.rows.first().id)
        runCurrent()
        assertTrue(f.state.dirty)

        f.holder.requestLeave()
        runCurrent()
        assertTrue(f.state.confirmLeave)
        assertTrue(f.events.isEmpty())

        f.holder.cancelLeave()
        runCurrent()
        assertFalse(f.state.confirmLeave)
        assertEquals("Альфа", f.state.bank.text)
        assertFalse(f.rows.first().checked)
        assertNotNull(f.pending[f.importId])

        f.holder.requestLeave()
        f.holder.confirmLeave()
        runCurrent()
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Leave), f.events)
        assertFalse(f.state.confirmLeave)
        assertTrue(store.banks().first().isEmpty())
        assertNull(f.pending[f.importId])
    }

    @Test
    fun leavingIsIgnoredWhileASaveRuns() = runTest {
        // The write may already be committing: a "discard" must not close the confirmation as if
        // nothing was saved, and the saved month must still reach the overview.
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        runCurrent()
        assertTrue(f.state.dirty)
        assertTrue(f.state.canSave)

        dispatcher.hold()
        f.holder.save()
        runCurrent()
        assertTrue(f.state.saving)

        f.holder.requestLeave()
        runCurrent()
        assertFalse(f.state.confirmLeave)
        f.holder.confirmLeave()
        runCurrent()
        assertTrue(f.events.isEmpty())
        assertNotNull(f.pending[f.importId])

        dispatcher.release()
        runCurrent()
        assertFalse(f.state.saving)
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(december)), f.events)
        assertTrue(store.rulesOf("Альфа", december).isNotEmpty())
        assertNull(f.pending[f.importId])
    }

    @Test
    fun inputIsIgnoredWhileASaveRuns() = runTest {
        // The save writes the rows taken when it started and closes the confirmation on success: a
        // change made meanwhile would be silently lost, so it must not be accepted at all.
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val f = confirmation(store)
        f.holder.onBankChange("Альфа")
        runCurrent()

        dispatcher.hold()
        f.holder.save()
        runCurrent()
        assertTrue(f.state.saving)
        val before = f.state
        val first = f.rows[0].id

        f.holder.onBankChange("Сбер")
        f.holder.pickMonth(MonthChoice.NEXT)
        f.holder.toggleRow(first)
        f.holder.onRowCategoryTextChange(first, "Рест")
        f.holder.pickRowCategory(first, restaurants)
        f.holder.onRowPercentChange(first, "9")
        f.holder.setRowUpTo(first, true)
        f.holder.removeRow(first)
        assertNull(f.holder.addRow())
        runCurrent()
        assertEquals(before, f.state)

        dispatcher.release()
        runCurrent()
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(december)), f.events)
        assertEquals(Percent.parse("5"), store.rulesOf("Альфа", december).single { it.categoryId == taxi.id }.percent)
        assertTrue(store.rulesOf("Сбер", YearMonth(2027, 1)).isEmpty())
    }

    @Test
    fun aMissingImportCannotBeSaved() = runTest {
        val f = confirmation(testStore(), entries = null)
        f.holder.onBankChange("Альфа")
        runCurrent()

        assertTrue(f.state.importMissing)
        assertTrue(f.rows.isEmpty())
        assertFalse(f.state.canSave)
    }

    // --- Drafts across a month change ---

    @Test
    fun anExpiredMonthAcrossTheYearBoundaryMustBePickedAgain() = runTest {
        val store = testStore()
        val f = confirmation(store, date = LocalDate(2026, 12, 31))
        f.holder.onBankChange("Альфа")
        f.holder.toggleRow(f.rows.last().id)
        runCurrent()
        assertEquals(december, f.state.month.selected)
        val rows = f.rows

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertNull(f.state.month.selected)
        assertTrue(f.state.month.monthExpired)
        assertEquals(january, f.state.month.current)
        assertEquals(rows, f.rows)
        assertEquals("Альфа", f.state.bank.text)
        assertFalse(f.state.canSave)
        f.holder.save()
        runCurrent()
        assertTrue(f.events.isEmpty())

        // The default is not re-applied when the bank changes.
        f.holder.onBankChange("Бета")
        runCurrent()
        assertNull(f.state.month.selected)

        f.holder.pickMonth(MonthChoice.CURRENT)
        runCurrent()
        assertTrue(f.state.canSave)
        f.holder.save()
        runCurrent()
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(january)), f.events)
        assertEquals(4, store.rulesOf("Бета", january).size)
    }

    @Test
    fun aNextMonthSelectionIsKeptAcrossTheYearBoundary() = runTest {
        val f = confirmation(testStore(), date = LocalDate(2026, 12, 31))
        f.holder.onBankChange("Альфа")
        f.holder.pickMonth(MonthChoice.NEXT)
        runCurrent()

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(january, f.state.month.selected)
        assertFalse(f.state.month.monthExpired)
        assertTrue(f.state.canSave)
    }

    // --- Launcher ---

    @Test
    fun theLauncherKeepsRecognisedPagesForTheConfirmation() = runTest {
        val pages = ws.karmanov.mycashback.ui.testing.realPages("tiles-2col", "vision")
        val source = FakeScreenshotSource(ScreenshotResult.Pages(pages))
        val pending = PendingImports()
        val launcher = ImportLauncher(source, pending)

        val outcome = assertIs<ImportOutcome.Confirm>(launcher.pick())

        assertEquals(1, source.picks)
        assertEquals(ws.karmanov.mycashback.core.importing.CashbackImport.entries(pages), pending[outcome.importId])
        val second = assertIs<ImportOutcome.Confirm>(launcher.pick())
        assertTrue(second.importId != outcome.importId)
    }

    @Test
    fun theLauncherReportsCancelAndFailure() = runTest {
        val source = FakeScreenshotSource()
        val pending = PendingImports()
        val launcher = ImportLauncher(source, pending)

        assertEquals(ImportOutcome.Cancelled, launcher.pick())

        source.result = ScreenshotResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        assertEquals(ImportOutcome.Failed(UiMessage.ScreenshotFailed(ScreenshotFailure.IMAGE_UNREADABLE)), launcher.pick())

        source.result = ScreenshotResult.Failed(ScreenshotFailure.RECOGNITION_FAILED)
        assertEquals(ImportOutcome.Failed(UiMessage.ScreenshotFailed(ScreenshotFailure.RECOGNITION_FAILED)), launcher.pick())

        source.failure = IllegalStateException("picker crashed (test)")
        assertEquals(ImportOutcome.Failed(UiMessage.ScreenshotFailed(ScreenshotFailure.RECOGNITION_FAILED)), launcher.pick())
        assertEquals(4, source.picks)
    }

    @Test
    fun anEmptyImportIsNothingRecognised() = runTest {
        val blank = listOf(OcrPage(imageWidth = 1080, imageHeight = 2400, lines = emptyList()))
        val source = FakeScreenshotSource(ScreenshotResult.Pages(blank))
        val pending = PendingImports()
        val launcher = ImportLauncher(source, pending)

        assertEquals(ImportOutcome.NothingRecognised, launcher.pick())
        assertEquals(ImportOutcome.NothingRecognised, launcher.fromPages(emptyList()))
        // Nothing was kept: the next import gets the first id.
        assertEquals(1L, pending.put(emptyList()))
    }

    @Test
    fun deliveredPagesFollowTheSamePath() = runTest {
        val source = FakeScreenshotSource()
        val pending = PendingImports()
        val launcher = ImportLauncher(source, pending)
        val outcomes = mutableListOf<ImportOutcome>()
        backgroundScope.launch { launcher.delivered.toList(outcomes) }
        runCurrent()

        source.deliver(ws.karmanov.mycashback.ui.testing.realPages("rows-dark", "paddle"))
        source.deliver(emptyList())
        runCurrent()

        assertEquals(2, outcomes.size)
        val confirm = assertIs<ImportOutcome.Confirm>(outcomes[0])
        assertNotNull(pending[confirm.importId])
        assertEquals(ImportOutcome.NothingRecognised, outcomes[1])
        assertEquals(0, source.picks)
    }
}
