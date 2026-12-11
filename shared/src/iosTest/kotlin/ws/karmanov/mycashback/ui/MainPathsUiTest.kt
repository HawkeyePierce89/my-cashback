package ws.karmanov.mycashback.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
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
import ws.karmanov.mycashback.ui.importing.FakeScreenshotSource
import ws.karmanov.mycashback.ui.importing.ImportTags
import ws.karmanov.mycashback.ui.importing.ScreenshotResult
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
        val source = FakeScreenshotSource(ScreenshotResult.Pages(pages))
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
        val source = FakeScreenshotSource(ScreenshotResult.Pages(pages))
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
        val source = FakeScreenshotSource(ScreenshotResult.Pages(realPages("rows-selectable", "vision")))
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
        val source = FakeScreenshotSource(ScreenshotResult.Pages(realPages("rows-selectable", "vision")))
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

        source.deliver(pages)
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
        val source = FakeScreenshotSource(ScreenshotResult.Pages(pages))
        setContent { App(AppContainer(store, clock, screenshotSource = source)) }
        openConfirmation()
        onNodeWithTag(EditorTags.BANK).performTextInput("Тестбанк")
        awaitNode(hasTestTag(EditorTags.SAVE) and isEnabled())

        // The clock stands still, so the saving confirmation is still composed (and collecting) while
        // the delivered one opens over it and the save finishes underneath.
        mainClock.autoAdvance = false
        onNodeWithTag(EditorTags.SAVE).performClick()
        source.deliver(pages)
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

    /** From the empty overview: "add", then "from screenshots", up to the confirmation screen. */
    private fun ComposeUiTest.openConfirmation() {
        awaitNode(hasText("Пока нет ни одной категории кешбэка"))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText("Из скриншотов"))
        onNodeWithText("Из скриншотов").performClick()
        awaitNode(hasText("Проверьте категории"))
        awaitNode(hasTestTag(ImportTags.check(0)))
    }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.count(matcher: SemanticsMatcher): Int =
    onAllNodes(matcher).fetchSemanticsNodes().size

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitNode(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) > 0 }

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.awaitGone(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) == 0 }
