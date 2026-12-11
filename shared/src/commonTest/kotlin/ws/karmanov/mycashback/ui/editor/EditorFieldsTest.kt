@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.editor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.CategoryResolution
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.ui.app.AppSession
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditorFieldsTest {
    private val november = YearMonth(2026, 11)
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)

    private suspend fun CashbackStore.save(bank: String, month: YearMonth, current: YearMonth = month) {
        val result = saveManualRule(bank, month, current, CategoryChoice.Known("taxi"), Percent.parse("5")!!, upTo = false)
        assertIs<StoreResult.Ok<*>>(result)
    }

    // --- BankField ---

    @Test
    fun bankSuggestionsComeMostRecentlyUsedFirst() = runTest {
        val store = testStore()
        store.save("Тинькофф", december)
        store.save("Альфа-Банк", december)
        store.save("Сбер", december)
        val field = BankField(store, backgroundScope, onFailure = {})
        runCurrent()

        assertEquals(listOf("Сбер", "Альфа-Банк", "Тинькофф"), field.state.value.suggestions.map { it.name })

        // Using a bank moves it to the front.
        store.save("Тинькофф", december)
        runCurrent()
        assertEquals(listOf("Тинькофф", "Сбер", "Альфа-Банк"), field.state.value.suggestions.map { it.name })
    }

    @Test
    fun bankSuggestionsAreFilteredByFoldedSubstringAsTheUserTypes() = runTest {
        val store = testStore()
        store.save("Тинькофф", december)
        store.save("Альфа-Банк", december)
        store.save("Ёлка Банк", december)
        val field = BankField(store, backgroundScope, onFailure = {})
        runCurrent()

        field.onTextChange("банк")
        runCurrent()
        assertEquals(listOf("Ёлка Банк", "Альфа-Банк"), field.state.value.suggestions.map { it.name })

        field.onTextChange("  ЕЛКА  ")
        runCurrent()
        assertEquals(listOf("Ёлка Банк"), field.state.value.suggestions.map { it.name })

        // A new name is allowed: no suggestion, but the text stays.
        field.onTextChange("Новый банк")
        runCurrent()
        assertEquals("Новый банк", field.state.value.text)
        assertEquals(emptyList(), field.state.value.suggestions)
        assertFalse(field.state.value.isBlank)

        field.onTextChange("   ")
        runCurrent()
        assertEquals(3, field.state.value.suggestions.size)
        assertTrue(field.state.value.isBlank)
    }

    @Test
    fun pickingABankSuggestionSetsItsName() = runTest {
        val store = testStore()
        store.save("Альфа-Банк", december)
        val field = BankField(store, backgroundScope, initial = "аль", onFailure = {})
        runCurrent()
        assertEquals("аль", field.state.value.text)

        field.pick(field.state.value.suggestions.single())
        runCurrent()
        assertEquals("Альфа-Банк", field.text.value)
        assertEquals("Альфа-Банк", field.state.value.text)
    }

    @Test
    fun aBankListFailureIsReportedAndTypingStillWorks() = runTest {
        val driver = FailingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver })
        driver.failing = true
        var failures = 0
        val field = BankField(store, backgroundScope, onFailure = { failures++ })
        runCurrent()
        assertEquals(1, failures)

        field.onTextChange("Альфа")
        runCurrent()
        assertEquals("Альфа", field.state.value.text)
        assertEquals(emptyList(), field.state.value.suggestions)
    }

    @Test
    fun bankSuggestionsReportOnceAndComeBackAfterTheBackoff() = runTest {
        val driver = FailingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver })
        store.save("Альфа-Банк", december)
        driver.failing = true
        var failures = 0
        val field = BankField(store, backgroundScope, onFailure = { failures++ })
        runCurrent()
        advanceTimeBy(1_000 + 2_000 + 1)
        runCurrent()
        assertEquals(1, failures, "one report per failure streak")
        assertEquals(emptyList(), field.state.value.suggestions)

        driver.failing = false
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(listOf("Альфа-Банк"), field.state.value.suggestions.map { it.name })
        assertEquals(1, failures)
    }

    // --- MonthField ---

    private class MonthFixture(val clock: FakeClock, val session: AppSession, val bank: MutableStateFlow<String>, val month: MonthField) {
        val state: MonthFieldState get() = month.state.value
    }

    private fun TestScope.monthFixture(
        store: CashbackStore,
        date: LocalDate,
        bank: String = "",
        initial: YearMonth? = null,
        onFailure: () -> Unit = {},
    ): MonthFixture {
        val clock = FakeClock(date)
        val session = AppSession(store, clock, backgroundScope)
        val bankName = MutableStateFlow(bank)
        val field = MonthField(store, session, backgroundScope, initial, bankName, onFailure)
        runCurrent()
        return MonthFixture(clock, session, bankName, field)
    }

    @Test
    fun theMonthDefaultOnThe21stAndThe22ndOfA31DayMonth() = runTest {
        val store = testStore()
        store.save("Альфа", december)

        // The 21st: 11 days left, so the current month whatever the bank has.
        assertEquals(december, monthFixture(store, LocalDate(2026, 12, 21), bank = "Альфа").state.selected)
        assertEquals(december, monthFixture(store, LocalDate(2026, 12, 21), bank = "Тинькофф").state.selected)

        // The 22nd: 10 days left, so the next month for a bank with current-month rules only.
        val withRules = monthFixture(store, LocalDate(2026, 12, 22), bank = "Альфа")
        assertEquals(january, withRules.state.selected)
        assertEquals(MonthChoice.NEXT, withRules.state.selectedChoice)
        assertFalse(withRules.state.pickedByHand)
        assertEquals(listOf(december, january), withRules.state.choices)

        val withoutRules = monthFixture(store, LocalDate(2026, 12, 22), bank = "Тинькофф")
        assertEquals(december, withoutRules.state.selected)
        assertEquals(MonthChoice.CURRENT, withoutRules.state.selectedChoice)
    }

    @Test
    fun theDefaultIsReEvaluatedWhenTheBankChanges() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = monthFixture(store, LocalDate(2026, 12, 22))
        assertEquals(december, f.state.selected)

        f.bank.value = "  альфа "
        runCurrent()
        assertEquals(january, f.state.selected)

        f.bank.value = "Тинькофф"
        runCurrent()
        assertEquals(december, f.state.selected)
    }

    @Test
    fun aManualPickStopsTheReEvaluation() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = monthFixture(store, LocalDate(2026, 12, 22), bank = "Тинькофф")
        assertEquals(december, f.state.selected)

        f.month.pick(MonthChoice.NEXT)
        assertTrue(f.state.pickedByHand)
        assertEquals(january, f.state.selected)

        f.bank.value = "Альфа"
        runCurrent()
        f.bank.value = "Сбер"
        runCurrent()
        assertEquals(january, f.state.selected)

        f.month.pick(december)
        f.bank.value = "Альфа"
        runCurrent()
        assertEquals(december, f.state.selected)
    }

    @Test
    fun aDefaultThatArrivesAfterAManualPickDoesNotOverwriteIt() = runTest {
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        store.save("Альфа", december)
        val f = monthFixture(store, LocalDate(2026, 12, 22), bank = "Тинькофф")
        assertEquals(december, f.state.selected)

        // "Альфа" has December rules, so its default on the 22nd is January; the lookup is held.
        dispatcher.hold()
        f.bank.value = "Альфа"
        runCurrent()
        assertEquals(1, dispatcher.heldCount, "the default lookup waits on the held store dispatcher")

        f.month.pick(MonthChoice.CURRENT)
        dispatcher.release()
        runCurrent()

        assertEquals(december, f.state.selected, "the late default kept the user's pick")
        assertTrue(f.state.pickedByHand)
    }

    @Test
    fun aPrefilledMonthCountsAsPickedByHand() = runTest {
        val store = testStore()
        store.save("Альфа", december)
        val f = monthFixture(store, LocalDate(2026, 12, 22), bank = "Сбер", initial = december)
        assertTrue(f.state.pickedByHand)
        assertEquals(december, f.state.selected)

        f.bank.value = "Альфа"
        runCurrent()
        assertEquals(december, f.state.selected)
    }

    @Test
    fun aPreloadedMonthThatIsNotWritableStartsExpired() = runTest {
        val f = monthFixture(testStore(), LocalDate(2026, 12, 11), initial = november)
        assertNull(f.state.selected)
        assertTrue(f.state.monthExpired)
    }

    @Test
    fun aWritableSelectionIsKeptAcrossAMonthChange() = runTest {
        val f = monthFixture(testStore(), LocalDate(2026, 12, 31))
        f.month.pick(january)

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(january, f.state.current)
        assertEquals(january, f.state.selected)
        assertEquals(MonthChoice.CURRENT, f.state.selectedChoice)
        assertFalse(f.state.monthExpired)
    }

    @Test
    fun anExpiredSelectionIsClearedAndTheDefaultIsNotReApplied() = runTest {
        val store = testStore()
        val f = monthFixture(store, LocalDate(2026, 12, 31))
        assertEquals(december, f.state.selected)

        f.clock.date = LocalDate(2027, 1, 1)
        f.session.onForeground()
        runCurrent()

        assertEquals(january, f.state.current)
        assertNull(f.state.selected)
        assertNull(f.state.selectedChoice)
        assertTrue(f.state.monthExpired)
        assertEquals(listOf(january, YearMonth(2027, 2)), f.state.choices)

        // Changing the bank does not re-apply the default.
        f.bank.value = "Альфа"
        runCurrent()
        assertNull(f.state.selected)

        // An explicit pick clears the expiry.
        f.month.pick(MonthChoice.CURRENT)
        assertEquals(january, f.state.selected)
        assertFalse(f.state.monthExpired)
        assertTrue(f.state.pickedByHand)
    }

    @Test
    fun aPickOutsideTheChoicesIsRejected() = runTest {
        val f = monthFixture(testStore(), LocalDate(2026, 12, 11))
        kotlin.test.assertFailsWith<IllegalArgumentException> { f.month.pick(november) }
        assertEquals(december, f.state.selected)
    }

    @Test
    fun aFailedDefaultCheckIsReportedAndKeepsTheSelection() = runTest {
        val driver = FailingDriver(inMemoryDriver())
        val store = testStore(openDriver = { driver })
        var failures = 0
        val f = monthFixture(store, LocalDate(2026, 12, 22), onFailure = { failures++ })
        assertEquals(december, f.state.selected)

        driver.failing = true
        f.bank.value = "Альфа"
        runCurrent()
        assertEquals(1, failures)
        assertEquals(december, f.state.selected)
    }

    // --- CategoryPicker ---

    @Test
    fun thePickerSearchesByAliasWithTheBaseRateFirst() {
        val all = CategoryPicker.empty()
        assertEquals(CategoryDictionary.BASE_RATE_ID, all.suggestions.first().id)
        assertEquals(CategoryDictionary.categories.size, all.suggestions.size)
        assertNull(all.choice)
        assertFalse(all.offersNew)

        // "Продукты" is an alias of "Супермаркеты".
        val byAlias = all.onTextChange("продукты")
        assertTrue("supermarkets" in byAlias.suggestions.map { it.id })

        val everything = all.onTextChange("все")
        assertEquals(CategoryDictionary.BASE_RATE_ID, everything.suggestions.first().id)
    }

    @Test
    fun anExactNameIsShownAsTheDictionaryCategory() {
        val picker = CategoryPicker.empty().onTextChange("  кафе ")
        assertEquals("restaurants", picker.category?.id)
        assertEquals(MatchKind.EXACT, picker.match)
        assertFalse(picker.offersNew)
        assertEquals(CategoryChoice.Known("restaurants"), picker.choice)
    }

    @Test
    fun aTolerantMatchIsShownAsTheDictionaryCategoryWithoutTheNewOption() {
        val picker = CategoryPicker.empty().onTextChange("Медицинскне клиники")
        assertEquals("medicine", picker.category?.id)
        assertEquals(MatchKind.TOLERANT, picker.match)
        assertFalse(picker.offersNew)
        assertEquals(CategoryDictionary.byId("medicine")!!.displayName, picker.displayName)
        assertEquals(CategoryChoice.Known("medicine"), picker.choice)
    }

    @Test
    fun anUnknownNameIsOfferedAsNew() {
        val picker = CategoryPicker.empty().onTextChange("  Лунные   прогулки ")
        assertTrue(picker.offersNew)
        assertNull(picker.category)
        assertEquals(CategoryResolution.New("Лунные прогулки", "лунные прогулки"), picker.resolution)
        assertEquals("Лунные прогулки", picker.displayName)
        assertEquals(CategoryChoice.FreeText("  Лунные   прогулки "), picker.choice)
        assertEquals(emptyList(), picker.suggestions)
    }

    @Test
    fun emptyTextOffersNothing() {
        for (text in listOf("", "   ", "...")) {
            val picker = CategoryPicker.empty().onTextChange(text)
            assertEquals(CategoryResolution.Empty, picker.resolution, text)
            assertFalse(picker.offersNew, text)
            assertNull(picker.choice, text)
            assertNull(picker.displayName, text)
        }
    }

    @Test
    fun pickingASuggestionAndTypingAgain() {
        val taxi = CategoryDictionary.byId("taxi")!!
        val picked = CategoryPicker.empty().onTextChange("такс").pick(taxi)
        assertEquals(taxi.displayName, picked.text)
        assertEquals(taxi, picked.picked)
        assertEquals(CategoryChoice.Known("taxi"), picked.choice)
        assertEquals(MatchKind.EXACT, picked.match)

        val retyped = picked.onTextChange("Лунные прогулки")
        assertNull(retyped.picked)
        assertTrue(retyped.offersNew)
    }

    @Test
    fun aStoredCategoryIsPreloaded() {
        val known = CategoryPicker.of("taxi", "whatever")
        assertEquals("taxi", known.picked?.id)
        assertEquals(CategoryDictionary.byId("taxi")!!.displayName, known.text)

        val unknown = CategoryPicker.of(null, "Лунные прогулки")
        assertNull(unknown.picked)
        assertEquals("Лунные прогулки", unknown.text)
        assertTrue(unknown.offersNew)

        // An id the dictionary no longer has falls back to its stored name.
        val gone = CategoryPicker.of("no_such_id", "Лунные прогулки")
        assertEquals("Лунные прогулки", gone.text)
        assertNull(gone.picked)

        assertEquals(CategoryPicker.of("taxi", "x"), CategoryPicker.empty().onTextChange("x").pick(CategoryDictionary.byId("taxi")!!))
    }

    // --- PercentField ---

    @Test
    fun percentValidation() {
        fun check(text: String, percent: String?, error: PercentError?) {
            val field = PercentField().onTextChange(text)
            assertEquals(percent, field.percent?.value, text)
            assertEquals(error, field.error, text)
            assertEquals(error, field.shownError, text)
        }
        check("0", null, PercentError.OUT_OF_RANGE)
        check("100", "100", null)
        check("100,5", null, PercentError.OUT_OF_RANGE)
        check("150", null, PercentError.OUT_OF_RANGE)
        check("1,5", "1.5", null)
        check("1.5", "1.5", null)
        check(" 7 ", "7", null)
        check("abc", null, PercentError.MALFORMED)
        check("5%", null, PercentError.MALFORMED)
        check("1,", null, PercentError.MALFORMED)
        check("", null, PercentError.EMPTY)
        check("   ", null, PercentError.EMPTY)
    }

    @Test
    fun anUneditedFieldHidesItsError() {
        val field = PercentField()
        assertEquals(PercentError.EMPTY, field.error)
        assertNull(field.shownError)
        assertEquals(PercentError.EMPTY, field.onTextChange("").shownError)
    }

    @Test
    fun aPreloadedPercentUsesAComma() {
        val field = PercentField.of(Percent.parse("1.5")!!)
        assertEquals("1,5", field.text)
        assertEquals("1.5", field.percent?.value)
        assertNull(field.error)
        assertFalse(field.edited)
    }
}
