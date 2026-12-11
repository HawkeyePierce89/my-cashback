package ws.karmanov.mycashback.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.CategoryDictionary
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.editor.EditorTags
import ws.karmanov.mycashback.ui.editor.PickerTags
import ws.karmanov.mycashback.ui.importing.FakeScreenshot
import ws.karmanov.mycashback.ui.importing.FakeScreenshotSource
import ws.karmanov.mycashback.ui.importing.ImportDialogTags
import ws.karmanov.mycashback.ui.importing.PickResult
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import ws.karmanov.mycashback.ui.importing.Screenshot
import ws.karmanov.mycashback.ui.importing.ImportTags
import ws.karmanov.mycashback.ui.importing.screenshotsOf
import ws.karmanov.mycashback.ui.overview.OverviewTags
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import ws.karmanov.mycashback.ui.testing.realPages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The main paths through the real app on the iOS simulator, with an in-memory store and a fake
 * clock set to December 11, 2026.
 */
@OptIn(ExperimentalTestApi::class)
class MainPathsUiTest {
    private val december = YearMonth(2026, 12)
    private val clock = FakeClock(LocalDate(2026, 12, 11))
    private val store: CashbackStore = createCashbackStore(::inMemoryDriver, Dispatchers.Default)

    private fun saveRule(bank: String, categoryId: String, percent: String) = runBlocking {
        val result = store.saveManualRule(
            bank, december, december, CategoryChoice.Known(categoryId), Percent.parse(percent)!!, upTo = false,
        )
        assertIs<StoreResult.Ok<*>>(result)
    }

    private fun rulesOf(bankName: String) = runBlocking {
        val bank = store.banks().first().firstOrNull { it.name == bankName } ?: return@runBlocking emptyList()
        store.bankRules(bank.id, december).first()
    }

    @Test
    fun addARuleByHandFromTheEmptyState() = runComposeUiTest {
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))

        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText("Новое правило"))
        onNodeWithTag(EditorTags.BANK).performTextInput("Альфа")
        onNodeWithTag(EditorTags.CATEGORY).performClick()
        awaitNode(hasTestTag(PickerTags.SEARCH))
        // The sheet's drag handle is described from the resources, not in the device language.
        onNodeWithContentDescription("Маркер перемещения").assertExists()
        assertEquals(0, count(hasContentDescription("Drag handle")))
        onNodeWithTag(PickerTags.SEARCH).performTextInput("такси")
        awaitNode(hasTestTag(PickerTags.suggestion("taxi")))
        onNodeWithTag(PickerTags.suggestion("taxi")).performClick()
        awaitGone(hasTestTag(PickerTags.SEARCH))
        onNodeWithTag(EditorTags.PERCENT).performTextInput("5")
        awaitNode(hasTestTag(EditorTags.SAVE) and isEnabled())
        onNodeWithTag(EditorTags.SAVE).performClick()

        awaitNode(hasContentDescription("Такси, Альфа, 5%"))
        onNodeWithText("Декабрь 2026").assertIsDisplayed()
        assertEquals(listOf("taxi"), rulesOf("Альфа").map { it.categoryId })
    }

    @Test
    fun searchFiltersTheListAndSaysWhenNothingMatches() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        saveRule("Альфа", "pharmacies", "3")
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasContentDescription("Такси, Альфа, 5%"))
        awaitNode(hasContentDescription("Аптеки, Альфа, 3%"))

        onNodeWithTag(OverviewTags.SEARCH).performTextInput("такс")
        awaitGone(hasContentDescription("Аптеки, Альфа, 3%"))
        onNodeWithContentDescription("Такси, Альфа, 5%").assertIsDisplayed()

        onNodeWithTag(OverviewTags.SEARCH).performTextInput("ффф")
        awaitNode(hasText("Ничего не найдено"))
        assertEquals(0, count(hasContentDescription("Такси, Альфа, 5%")))

        onNodeWithContentDescription("Очистить поиск").performClick()
        awaitNode(hasContentDescription("Аптеки, Альфа, 3%"))
        assertEquals(0, count(hasText("Ничего не найдено")))
    }

    @Test
    fun aRuleDeletedOnTheBankScreenLeavesTheOverview() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        saveRule("Альфа", "pharmacies", "3")
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasContentDescription("Такси, Альфа, 5%"))

        onNodeWithContentDescription("Такси, Альфа, 5%").performClick()
        awaitNode(hasContentDescription("Удалить правило «Такси»"))
        onNodeWithContentDescription("Удалить правило «Такси»").performClick()
        awaitGone(hasContentDescription("Удалить правило «Такси»"))
        onNodeWithContentDescription("Удалить правило «Аптеки»").assertIsDisplayed()

        onNodeWithContentDescription("Назад").performClick()
        awaitNode(hasContentDescription("Аптеки, Альфа, 3%"))
        assertEquals(0, count(hasContentDescription("Такси, Альфа, 5%")))
        assertEquals(listOf("pharmacies"), rulesOf("Альфа").map { it.categoryId })
    }

    @Test
    fun theConfirmationSavesTheCheckedRowsOfARealScreenshot() = runComposeUiTest {
        val pages = realPages("rows-selectable", "vision")
        val entries = CashbackImport.entries(pages)
        val source = FakeScreenshotSource.ofPages(pages)
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        openConfirmation()

        onNodeWithTag(EditorTags.BANK).performTextInput("Тестбанк")
        awaitNode(hasTestTag(EditorTags.SAVE) and isEnabled())
        onNodeWithTag(EditorTags.SAVE).performClick()

        awaitNode(hasText("Декабрь 2026"))
        awaitGone(hasText("Проверьте категории"))
        val expected = entries.filter { it.selected }
            .map { entry -> entry.categoryId?.let { CategoryDictionary.byId(it)?.displayName } ?: entry.displayName }
            .toSet()
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, rulesOf("Тестбанк").map { it.displayName }.toSet())
    }

    @Test
    fun aDirtyConfirmationAsksBeforeTheBackArrowLeaves() = runComposeUiTest {
        val pages = realPages("rows-selectable", "vision")
        val firstSelected = CashbackImport.entries(pages).first().selected
        val source = FakeScreenshotSource.ofPages(pages)
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        openConfirmation()

        val check = onNodeWithTag(ImportTags.check(0))
        if (firstSelected) check.assertIsOn() else check.assertIsOff()
        check.performClick()
        if (firstSelected) check.assertIsOff() else check.assertIsOn()

        onNodeWithContentDescription("Назад").performClick()
        awaitNode(hasText("Выйти без сохранения?"))
        onNodeWithText("Проверьте категории").assertIsDisplayed()

        onNodeWithText("Остаться").performClick()
        awaitGone(hasText("Выйти без сохранения?"))
        onNodeWithText("Проверьте категории").assertIsDisplayed()
        if (firstSelected) onNodeWithTag(ImportTags.check(0)).assertIsOff() else onNodeWithTag(ImportTags.check(0)).assertIsOn()

        onNodeWithContentDescription("Назад").performClick()
        awaitNode(hasText("Выйти без сохранения?"))
        onNodeWithText("Выйти").performClick()
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        assertEquals(0, count(hasText("Проверьте категории")))
        assertTrue(runBlocking { store.banks().first() }.isEmpty(), "nothing was saved")
    }

    @Test
    fun anUnchangedConfirmationLeavesAtOnce() = runComposeUiTest {
        val source = FakeScreenshotSource.ofPages(realPages("rows-selectable", "vision"))
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        openConfirmation()

        onNodeWithContentDescription("Назад").performClick()
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        assertEquals(0, count(hasText("Выйти без сохранения?")))
        assertEquals(0, count(hasText("Проверьте категории")))
    }

    @Test
    fun anImportFromTheHintIsPrefilledWithTheBank() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        // "Бета" has rules for January only, so the December overview lists it in the hint.
        runBlocking {
            val result = store.saveManualRule(
                "Бета", YearMonth(2027, 1), december, CategoryChoice.Known("taxi"), Percent.parse("3")!!, upTo = false,
            )
            assertIs<StoreResult.Ok<*>>(result)
        }
        val source = FakeScreenshotSource.ofPages(realPages("rows-selectable", "vision"))
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        awaitNode(hasContentDescription("Добавить категории для банка Бета"))

        onNodeWithContentDescription("Добавить категории для банка Бета").performClick()
        awaitNode(hasText("Из скриншотов"))
        onNodeWithText("Из скриншотов").performClick()
        awaitNode(hasText("Проверьте категории"))
        onNodeWithTag(EditorTags.BANK).assert(hasText("Бета"))

        awaitNode(hasTestTag(EditorTags.SAVE) and isEnabled())
        onNodeWithTag(EditorTags.SAVE).performClick()
        awaitGone(hasText("Проверьте категории"))
        assertTrue(rulesOf("Бета").isNotEmpty(), "the import was saved for the prefilled bank and month")
    }

    @Test
    fun aDeliveredImportSavedOverADirtyEditorReturnsToTheEditor() = runComposeUiTest {
        val pages = realPages("rows-selectable", "vision")
        val source = FakeScreenshotSource()
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText("Вручную"))
        onNodeWithText("Вручную").performClick()
        awaitNode(hasText("Новое правило"))
        onNodeWithTag(EditorTags.BANK).performTextInput("Альфа")

        source.deliver(screenshotsOf(pages))
        awaitNode(hasText("Проверьте категории"))
        onNodeWithTag(EditorTags.BANK).performTextInput("Тестбанк")
        awaitNode(hasTestTag(EditorTags.SAVE) and isEnabled())
        onNodeWithTag(EditorTags.SAVE).performClick()

        awaitGone(hasText("Проверьте категории"))
        awaitNode(hasText("Новое правило"))
        onNodeWithTag(EditorTags.BANK).assert(hasText("Альфа"))
        assertTrue(rulesOf("Тестбанк").isNotEmpty())
    }

    @Test
    fun aConfirmationSavedWhileADeliveredImportOpensDoesNotComeBack() = runComposeUiTest {
        val pages = realPages("rows-selectable", "vision")
        val source = FakeScreenshotSource.ofPages(pages)
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        openConfirmation()
        onNodeWithTag(EditorTags.BANK).performTextInput("Тестбанк")
        awaitNode(hasTestTag(EditorTags.SAVE) and isEnabled())

        // The clock stands still, so the saving confirmation is still composed (and collecting) while
        // the delivered one opens over it and the save finishes underneath.
        mainClock.autoAdvance = false
        onNodeWithTag(EditorTags.SAVE).performClick()
        source.deliver(screenshotsOf(pages))
        waitUntil(timeoutMillis = 10_000) { rulesOf("Тестбанк").isNotEmpty() }
        repeat(3) { mainClock.advanceTimeByFrame() }
        mainClock.autoAdvance = true

        awaitNode(hasText("Проверьте категории"))
        waitUntil(timeoutMillis = 10_000) { count(hasContentDescription("Назад")) == 1 }
        assertEquals(0, count(hasText("Тестбанк")), "the delivered confirmation is on top")
        onNodeWithContentDescription("Назад").performClick()

        // Leaving the delivered one goes back to the overview, not to the saved confirmation.
        awaitNode(hasText("Декабрь 2026"))
        awaitGone(hasText("Проверьте категории"))
    }

    // --- Recognition progress and the screenshot limit ---

    @Test
    fun theProgressDialogCountsTheScreenshotsAndCancelStaysOnTheOverview() = runComposeUiTest {
        val page = realPages("rows-selectable", "vision").single()
        val shots = List(2) { FakeScreenshot("shot-$it", page) }
        val hold = CompletableDeferred<Unit>()
        val source = FakeScreenshotSource(PickResult.Picked(shots))
        source.hold(shots[1], hold)
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        startImport()

        awaitNode(hasText("Распознаём скриншот 2 из 2"))
        onNodeWithTag(ImportDialogTags.PROGRESS_CANCEL).performClick()
        awaitGone(hasText("Распознаём скриншот 2 из 2"))
        hold.complete(Unit)
        waitForIdle()

        onNodeWithText("Пока нет ни одной категории кешбэка").assertIsDisplayed()
        assertEquals(0, count(hasText("Проверьте категории")))
        assertEquals<List<Screenshot>>(shots, source.recognised)
    }

    @Test
    fun aBackGestureCancelsTheRecognition() = runComposeUiTest {
        val back = BackGesture()
        val shot = FakeScreenshot("shot", realPages("rows-selectable", "vision").single())
        val hold = CompletableDeferred<Unit>()
        val source = FakeScreenshotSource(PickResult.Picked(listOf(shot)))
        source.hold(shot, hold)
        setContent {
            back.capture()
            App(AppContainer(store, clock, screenshotSource = source))
        }
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        back.attach(this)
        startImport()
        awaitNode(hasText("Распознаём скриншот 1 из 1"))

        back.complete(this)
        awaitGone(hasText("Распознаём скриншот 1 из 1"))
        hold.complete(Unit)
        waitForIdle()
        onNodeWithText("Пока нет ни одной категории кешбэка").assertIsDisplayed()
        assertEquals(0, count(hasText("Проверьте категории")))
    }

    @Test
    fun moreThanTheLimitAsksToPickAgain() = runComposeUiTest {
        val pages = realPages("rows-selectable", "vision")
        val source = FakeScreenshotSource.ofPages(pages)
        source.queuePick(PickResult.Picked(List(11) { FakeScreenshot("shot-$it", pages.single()) }))
        source.queuePick(PickResult.Picked(List(11) { FakeScreenshot("again-$it", pages.single()) }))
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        startImport()

        awaitNode(hasText("Можно выбрать не больше 10 скриншотов. Выбрано: 11."))
        assertEquals(emptyList(), source.recognised)
        onNodeWithText("Выбрать снова").performClick()
        waitUntil(timeoutMillis = 10_000) { source.picksMade == 2 }
        awaitNode(hasText("Можно выбрать не больше 10 скриншотов. Выбрано: 11."))
        onNodeWithText("Отмена").performClick()
        awaitGone(hasText("Можно выбрать не больше 10 скриншотов. Выбрано: 11."))
        onNodeWithText("Пока нет ни одной категории кешбэка").assertIsDisplayed()

        // The next pick (the default one) is within the limit.
        startImport()
        awaitNode(hasText("Проверьте категории"))
        assertEquals(1, source.recognised.size)
    }

    // --- The back gesture (the path the iOS edge swipe takes) ---

    @Test
    fun aBackGestureOnADirtyEditorAsksAndOnACleanOneLeaves() = runComposeUiTest {
        val back = BackGesture()
        setContent {
            back.capture()
            App(AppContainer(store, clock, screenshotSource = null))
        }
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        back.attach(this)

        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText("Новое правило"))
        onNodeWithTag(EditorTags.BANK).performTextInput("Альфа")
        back.complete(this)
        awaitNode(hasText("Выйти без сохранения?"))
        onNodeWithText("Остаться").performClick()
        awaitGone(hasText("Выйти без сохранения?"))
        onNodeWithTag(EditorTags.BANK).assert(hasText("Альфа"))

        back.complete(this)
        awaitNode(hasText("Выйти без сохранения?"))
        onNodeWithText("Выйти").performClick()
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        awaitGone(hasText("Новое правило"))

        // A clean editor leaves at once.
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText("Новое правило"))
        back.complete(this)
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        awaitGone(hasText("Новое правило"))
        assertEquals(0, count(hasText("Выйти без сохранения?")))
    }

    @Test
    fun aBackGestureOnADirtyConfirmationAsksAndOnACleanOneLeaves() = runComposeUiTest {
        val back = BackGesture()
        val source = FakeScreenshotSource.ofPages(realPages("rows-selectable", "vision"))
        setContent {
            back.capture()
            App(AppContainer(store, clock, screenshotSource = source))
        }
        openConfirmation()
        back.attach(this)

        onNodeWithTag(ImportTags.check(0)).performClick()
        back.complete(this)
        awaitNode(hasText("Выйти без сохранения?"))
        onNodeWithText("Остаться").performClick()
        awaitGone(hasText("Выйти без сохранения?"))
        onNodeWithText("Проверьте категории").assertIsDisplayed()

        back.complete(this)
        awaitNode(hasText("Выйти без сохранения?"))
        onNodeWithText("Выйти").performClick()
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        awaitGone(hasText("Проверьте категории"))

        // A clean confirmation leaves at once.
        openConfirmation()
        back.complete(this)
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        awaitGone(hasText("Проверьте категории"))
        assertEquals(0, count(hasText("Выйти без сохранения?")))
        assertTrue(runBlocking { store.banks().first() }.isEmpty(), "nothing was saved")
    }

    // --- Fast double clicks ---

    @Test
    fun aFastDoubleClickOnTheAddButtonPushesOneEditor() = runComposeUiTest {
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))

        onNodeWithTag(OverviewTags.ADD).doubleTap()
        awaitNode(hasText("Новое правило"))
        onNodeWithContentDescription("Назад").performClick()

        awaitGone(hasText("Новое правило"))
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
    }

    @Test
    fun aFastDoubleClickOnABankRowAndARuleRowPushesOneScreen() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasContentDescription("Такси, Альфа, 5%"))

        onNodeWithContentDescription("Такси, Альфа, 5%").doubleTap()
        awaitNode(hasContentDescription("Удалить правило «Такси»"))
        awaitSingle(hasText("Такси") and hasClickAction())

        onNode(hasText("Такси") and hasClickAction()).doubleTap()
        awaitNode(hasText("Правило"))
        onNodeWithContentDescription("Назад").performClick()
        awaitGone(hasText("Правило"))
        awaitNode(hasContentDescription("Удалить правило «Такси»"))

        onNodeWithContentDescription("Назад").performClick()
        awaitGone(hasContentDescription("Удалить правило «Такси»"))
        awaitNode(hasContentDescription("Такси, Альфа, 5%"))
        waitUntil(timeoutMillis = 10_000) { count(hasContentDescription("Назад")) == 0 }
    }

    @Test
    fun aFastDoubleClickOnABankInTheListPushesOneScreen() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasContentDescription("Такси, Альфа, 5%"))

        onNodeWithContentDescription("Банки").doubleTap()
        awaitSingle(hasText("Альфа") and hasClickAction())
        onNode(hasText("Альфа") and hasClickAction()).doubleTap()
        awaitNode(hasContentDescription("Удалить правило «Такси»"))

        onNodeWithContentDescription("Назад").performClick()
        awaitGone(hasContentDescription("Удалить правило «Такси»"))
        awaitSingle(hasText("Альфа") and hasClickAction())
        waitUntil(timeoutMillis = 10_000) { count(hasContentDescription("Назад")) == 1 }
        onNodeWithContentDescription("Назад").performClick()
        awaitNode(hasContentDescription("Такси, Альфа, 5%"))
        waitUntil(timeoutMillis = 10_000) { count(hasContentDescription("Назад")) == 0 }
    }

    @Test
    fun anImportThatRecognisesNothingOffersManualEntryWithThePrefill() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        // "Бета" has rules for January only, so the December overview lists it in the hint.
        saveJanuaryRule("Бета")
        val source = FakeScreenshotSource(PickResult.Picked(listOf(FakeScreenshot("blank"))))
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        awaitNode(hasContentDescription("Добавить категории для банка Бета"))

        onNodeWithContentDescription("Добавить категории для банка Бета").performClick()
        awaitNode(hasText("Из скриншотов"))
        onNodeWithText("Из скриншотов").performClick()
        awaitNode(hasText("Ничего не распознано"))
        onNodeWithText("На скриншотах не найдено категорий кешбэка.").assertIsDisplayed()
        assertEquals(0, count(hasText("Проверьте категории")))

        onNodeWithText("Ввести вручную").performClick()
        awaitNode(hasText("Новое правило"))
        awaitGone(hasText("Ничего не распознано"))
        onNodeWithTag(EditorTags.BANK).assert(hasText("Бета"))
    }

    @Test
    fun anUnreadableScreenshotShowsItsMessageAndStaysOnTheOverview() = runComposeUiTest {
        val shot = FakeScreenshot("unreadable")
        val source = FakeScreenshotSource(PickResult.Picked(listOf(shot)))
        source.answer(shot, RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE))
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }

        startImport()
        awaitNode(hasText("Не удалось открыть скриншот."))
        awaitGone(hasTestTag(ImportDialogTags.PROGRESS))
        assertEquals(0, count(hasText("Проверьте категории")))
        assertEquals(0, count(hasText("Ничего не распознано")))
        onNodeWithText("Пока нет ни одной категории кешбэка").assertIsDisplayed()
        assertEquals(listOf<Screenshot>(shot), source.recognised)
    }

    // --- Bank names that a raw route would misread ---

    @Test
    fun theHintOpensAnEditorWithTheExactBankName() = runComposeUiTest {
        saveRule("Альфа", "taxi", "5")
        for (bank in oddBanks) saveJanuaryRule(bank)
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }

        for (bank in oddBanks) {
            awaitNode(hasContentDescription("Добавить категории для банка $bank"))
            onNodeWithContentDescription("Добавить категории для банка $bank").performClick()
            awaitNode(hasText("Новое правило"))
            onNodeWithTag(EditorTags.BANK).assert(hasText(bank))
            onNodeWithContentDescription("Назад").performClick()
            awaitGone(hasText("Новое правило"))
        }
    }

    @Test
    fun theBankScreenAddOpensAnEditorWithTheExactBankName() = runComposeUiTest {
        for (bank in oddBanks) saveJanuaryRule(bank)
        setContent { App(AppContainer(store, clock, screenshotSource = null)) }
        awaitNode(hasContentDescription("Добавить категории для банка null"))

        for (bank in oddBanks) {
            onNodeWithContentDescription("Банки").performClick()
            awaitSingle(hasText(bank) and hasClickAction())
            onNode(hasText(bank) and hasClickAction()).performClick()
            awaitNode(hasContentDescription("Добавить правило"))
            onNodeWithContentDescription("Добавить правило").performClick()
            awaitNode(hasText("Новое правило"))
            onNodeWithTag(EditorTags.BANK).assert(hasText(bank))

            // Back to the overview: the editor, the bank screen and the banks list.
            repeat(3) {
                waitUntil(timeoutMillis = 10_000) { count(hasContentDescription("Назад")) == 1 }
                onNodeWithContentDescription("Назад").performClick()
                waitForIdle()
            }
            waitUntil(timeoutMillis = 10_000) { count(hasContentDescription("Назад")) == 0 }
        }
    }

    private val oddBanks = listOf("null", "50%/#1?")

    /** A rule of [bank] for January only, so the December overview lists the bank in the hint. */
    private fun saveJanuaryRule(bank: String) = runBlocking {
        val result = store.saveManualRule(
            bank, YearMonth(2027, 1), december, CategoryChoice.Known("taxi"), Percent.parse("3")!!, upTo = false,
        )
        assertIs<StoreResult.Ok<*>>(result)
    }

    /** From the empty overview: "add", then "from screenshots", up to the confirmation screen. */
    private fun ComposeUiTest.openConfirmation() {
        startImport()
        awaitNode(hasText("Проверьте категории"))
        awaitNode(hasTestTag(ImportTags.check(0)))
    }

    /** From the empty overview: "add", then "from screenshots". */
    private fun ComposeUiTest.startImport() {
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText("Из скриншотов"))
        onNodeWithText("Из скриншотов").performClick()
    }
}

/**
 * Dispatches back events through the host's [NavigationEventDispatcher], the path the iOS edge swipe
 * and the Android system back take, instead of tapping the top-bar arrow.
 */
private class BackGesture {
    private var dispatcher: NavigationEventDispatcher? = null
    private val input = DirectNavigationEventInput()

    /** Called in the test's content, above the app, to find the host's dispatcher. */
    @Composable
    fun capture() {
        dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "no dispatcher owner" }
            .navigationEventDispatcher
    }

    @OptIn(ExperimentalTestApi::class)
    fun attach(test: ComposeUiTest) = test.runOnIdle { checkNotNull(dispatcher).addInput(input) }

    /** A completed back gesture. */
    @OptIn(ExperimentalTestApi::class)
    fun complete(test: ComposeUiTest) {
        test.runOnIdle { input.backCompleted() }
        test.waitForIdle()
    }
}

/** Two taps in a row, delivered before the app can recompose in between. */
private fun SemanticsNodeInteraction.doubleTap() = performTouchInput {
    click()
    advanceEventTime(50)
    click()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.count(matcher: SemanticsMatcher): Int =
    onAllNodes(matcher).fetchSemanticsNodes().size

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitNode(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) > 0 }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitSingle(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) == 1 }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitGone(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) == 0 }
