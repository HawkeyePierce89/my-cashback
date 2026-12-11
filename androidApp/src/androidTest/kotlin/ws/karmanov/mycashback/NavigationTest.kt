package ws.karmanov.mycashback

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.AndroidComposeUiTestEnvironment
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.ui.App
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.editor.EditorTags
import ws.karmanov.mycashback.ui.importing.ImportDialogTags
import ws.karmanov.mycashback.ui.importing.ImportState
import ws.karmanov.mycashback.ui.importing.ImportTags
import ws.karmanov.mycashback.ui.importing.PickResult
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.Screenshot
import ws.karmanov.mycashback.ui.importing.ScreenshotSource
import ws.karmanov.mycashback.ui.overview.OverviewTags
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Navigation of the real app on the Android emulator (API 26 through
 * `tools/android/connected-api26.sh`): system back on dirty screens, fast double clicks, bank names a
 * raw route would misread, the screenshot import across the Activity lifecycle and a state restore,
 * and the foreground hook driven through the Activity lifecycle. Each test
 * runs on an in-memory store with a test clock set to December 11, 2026.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NavigationTest {
    private val november = YearMonth(2026, 11)
    private val december = YearMonth(2026, 12)
    private val january = YearMonth(2027, 1)
    private val clock = TestClock(LocalDate(2026, 12, 11))
    private val store: CashbackStore = inMemoryStore()

    private fun container(source: ScreenshotSource? = null): AppContainer = testContainer(store, clock, source)

    // --- System back on dirty screens ---

    @Test
    fun systemBackOnADirtyEditorAsksAndOnACleanOneLeaves() = runAppTest {
        setContent { App(container()) }
        awaitNode(hasText(EMPTY_OVERVIEW))

        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText(NEW_RULE))
        onNodeWithTag(EditorTags.BANK).performTextInput("Альфа")
        systemBack()
        awaitNode(hasText(LEAVE_TITLE))
        onNodeWithText("Остаться").performClick()
        awaitGone(hasText(LEAVE_TITLE))
        onNodeWithTag(EditorTags.BANK).assert(hasText("Альфа"))

        systemBack()
        awaitNode(hasText(LEAVE_TITLE))
        onNodeWithText("Выйти").performClick()
        awaitNode(hasText(EMPTY_OVERVIEW))
        awaitGone(hasText(NEW_RULE))

        // A clean editor leaves at once.
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText(NEW_RULE))
        systemBack()
        awaitNode(hasText(EMPTY_OVERVIEW))
        awaitGone(hasText(NEW_RULE))
        assertEquals(0, count(hasText(LEAVE_TITLE)))
    }

    @Test
    fun systemBackOnADirtyConfirmationAsksAndOnACleanOneLeaves() = runAppTest {
        // The picked screenshots go through the real import session, which keeps the entries in PendingImports.
        val source = TestScreenshotSource(listOf(ocrPage("5% Такси", "3% Аптеки")))
        setContent { App(container(source)) }
        openConfirmation()

        onNodeWithTag(ImportTags.check(0)).assertIsOn()
        onNodeWithTag(ImportTags.check(0)).performClick()
        onNodeWithTag(ImportTags.check(0)).assertIsOff()
        systemBack()
        awaitNode(hasText(LEAVE_TITLE))
        onNodeWithText("Остаться").performClick()
        awaitGone(hasText(LEAVE_TITLE))
        onNodeWithText(CONFIRMATION).assertIsDisplayed()
        onNodeWithTag(ImportTags.check(0)).assertIsOff()

        systemBack()
        awaitNode(hasText(LEAVE_TITLE))
        onNodeWithText("Выйти").performClick()
        awaitNode(hasText(EMPTY_OVERVIEW))
        awaitGone(hasText(CONFIRMATION))

        // A clean confirmation leaves at once.
        openConfirmation()
        systemBack()
        awaitNode(hasText(EMPTY_OVERVIEW))
        awaitGone(hasText(CONFIRMATION))
        assertEquals(0, count(hasText(LEAVE_TITLE)))
        assertTrue(runBlocking { store.banks().first() }.isEmpty(), "nothing was saved")
    }

    // --- The screenshot import across the lifecycle ---

    @Test
    fun aFinishedImportWaitsUntilTheScreenIsResumed() = runAppTest { scenario ->
        val gate = CompletableDeferred<Unit>()
        val source = object : ScreenshotSource by TestScreenshotSource(listOf(ocrPage("5% Такси"))) {
            // The picker answers while the app is paused under it.
            override suspend fun pickScreenshots(limit: Int): PickResult {
                gate.await()
                return PickResult.Picked(listOf(TestScreenshot(ocrPage("5% Такси"))))
            }
        }
        val container = container(source)
        setContent { App(container) }
        awaitNode(hasText(EMPTY_OVERVIEW))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText(FROM_SCREENSHOTS))
        onNodeWithText(FROM_SCREENSHOTS).performClick()

        // Paused, the Activity has no Compose root the test can query: the session shows that the
        // finished import is not acted on (it is consumed only after the navigation).
        scenario.moveToState(Lifecycle.State.STARTED)
        gate.complete(Unit)
        runBlocking { withTimeout(TIMEOUT) { container.importSession!!.state.first { it is ImportState.Finished } } }
        Thread.sleep(500)
        assertIs<ImportState.Finished>(container.importSession!!.state.value, "not acted on while the overview is paused")

        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitNode(hasText(CONFIRMATION))
        waitUntil(timeoutMillis = TIMEOUT) { container.importSession!!.state.value == ImportState.Idle }
    }

    @Test
    fun theNothingRecognisedDialogSurvivesAStateRestore() = runAppTest {
        val container = container(TestScreenshotSource(listOf(ocrPage())))
        val restoration = StateRestorationTester(this)
        restoration.setContent { App(container) }
        awaitNode(hasText(EMPTY_OVERVIEW))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText(FROM_SCREENSHOTS))
        onNodeWithText(FROM_SCREENSHOTS).performClick()
        awaitNode(hasText(NOTHING_RECOGNISED))
        waitUntil(timeoutMillis = TIMEOUT) { container.importSession!!.state.value == ImportState.Idle }

        // The import is consumed: only the saved state brings the dialog back.
        restoration.emulateSaveAndRestore()
        awaitNode(hasText(NOTHING_RECOGNISED))
        onNodeWithText(ENTER_BY_HAND).performClick()
        awaitNode(hasText(NEW_RULE))
        awaitGone(hasText(NOTHING_RECOGNISED))
    }

    @Test
    fun systemBackOnTheProgressCancelsTheImport() = runAppTest {
        val recognising = CompletableDeferred<Unit>()
        val source = object : ScreenshotSource by TestScreenshotSource(listOf(ocrPage("5% Такси"))) {
            override suspend fun recognise(screenshot: Screenshot): RecognitionResult {
                recognising.complete(Unit)
                awaitCancellation()
            }
        }
        val container = container(source)
        setContent { App(container) }
        awaitNode(hasText(EMPTY_OVERVIEW))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText(FROM_SCREENSHOTS))
        onNodeWithText(FROM_SCREENSHOTS).performClick()
        awaitNode(hasTestTag(ImportDialogTags.PROGRESS))
        runBlocking { withTimeout(TIMEOUT) { recognising.await() } }

        // A real back key, which goes to the focused window: the dialog's.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        awaitGone(hasTestTag(ImportDialogTags.PROGRESS))
        waitUntil(timeoutMillis = TIMEOUT) { container.importSession!!.state.value == ImportState.Idle }
        awaitNode(hasText(EMPTY_OVERVIEW))
        assertEquals(0, count(hasText(CONFIRMATION)))
    }

    // --- Fast double clicks ---

    @Test
    fun aDoubleClickOnABankRowPushesOneScreen() = runAppTest {
        store.saveTaxiRule("Альфа", december, december)
        setContent { App(container()) }
        awaitNode(hasContentDescription(TAXI_ROW))

        // The overview row opens the bank screen once.
        doubleClick(onNodeWithContentDescription(TAXI_ROW))
        awaitNode(hasContentDescription(DELETE_TAXI))
        backArrowsBackTo(hasContentDescription(TAXI_ROW), screens = 1)

        // So does the bank row of the banks list.
        onNodeWithContentDescription("Банки").performClick()
        awaitSingle(hasText("Альфа") and hasClickAction())
        doubleClick(onNode(hasText("Альфа") and hasClickAction()))
        awaitNode(hasContentDescription(DELETE_TAXI))
        backArrowsBackTo(hasContentDescription(TAXI_ROW), screens = 2)
    }

    // --- Bank names that a raw route would misread ---

    @Test
    fun oddBankNamesReachTheEditorExactly() = runAppTest {
        store.saveTaxiRule("Альфа", december, december)
        // Rules for January only, so the December overview lists these banks in the hint.
        for (bank in ODD_BANKS) store.saveTaxiRule(bank, january, december)
        setContent { App(container()) }

        for (bank in ODD_BANKS) {
            awaitNode(hasContentDescription("Добавить категории для банка $bank"))
            onNodeWithContentDescription("Добавить категории для банка $bank").performClick()
            awaitNode(hasText(NEW_RULE))
            onNodeWithTag(EditorTags.BANK).assert(hasText(bank))
            backArrowsBackTo(hasContentDescription(TAXI_ROW), screens = 1)
        }

        for (bank in ODD_BANKS) {
            onNodeWithContentDescription("Банки").performClick()
            awaitSingle(hasText(bank) and hasClickAction())
            onNode(hasText(bank) and hasClickAction()).performClick()
            awaitNode(hasContentDescription("Добавить правило"))
            onNodeWithContentDescription("Добавить правило").performClick()
            awaitNode(hasText(NEW_RULE))
            onNodeWithTag(EditorTags.BANK).assert(hasText(bank))
            // The editor, the bank screen and the banks list.
            backArrowsBackTo(hasContentDescription(TAXI_ROW), screens = 3)
        }
    }

    // --- The foreground hook through the Activity lifecycle ---

    @Test
    fun aReturnToTheForegroundInANewMonthRunsTheCleanup() = runAppTest { scenario ->
        clock.date = LocalDate(2026, 11, 30)
        store.saveTaxiRule("Альфа", november, november)
        val container = container()
        setContent { App(container) }
        waitUntil(timeoutMillis = TIMEOUT) { container.session.cleanedMonth.value == november }
        awaitNode(hasText("Ноябрь 2026"))

        // In the background over midnight into December: nothing looks at the date.
        scenario.moveToState(Lifecycle.State.CREATED)
        clock.date = LocalDate(2026, 12, 1)
        assertEquals(november, container.session.currentMonth.value)
        assertEquals(november, container.session.cleanedMonth.value)

        // Back in the foreground: the date is refreshed and November is deleted.
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitUntil(timeoutMillis = TIMEOUT) { container.session.cleanedMonth.value == december }
        assertEquals(december, container.session.currentMonth.value)
        val bank = runBlocking { store.banks().first().single() }
        assertTrue(runBlocking { store.bankRules(bank.id, november).first() }.isEmpty(), "November's rules are deleted")
        awaitNode(hasText("Декабрь 2026"))
    }

    /** From the empty overview: "add", then "from screenshots", up to the confirmation screen. */
    private fun AndroidComposeUiTest<ComponentActivity>.openConfirmation() {
        awaitNode(hasText(EMPTY_OVERVIEW))
        onNodeWithTag(OverviewTags.ADD).performClick()
        awaitNode(hasText(FROM_SCREENSHOTS))
        onNodeWithText(FROM_SCREENSHOTS).performClick()
        awaitNode(hasText(CONFIRMATION))
        awaitNode(hasTestTag(ImportTags.check(0)))
    }

    /** Taps the top-bar back arrow [screens] times and waits until [home] is shown with no arrow left. */
    private fun AndroidComposeUiTest<ComponentActivity>.backArrowsBackTo(home: SemanticsMatcher, screens: Int) {
        repeat(screens) {
            awaitSingle(hasContentDescription(BACK))
            onNodeWithContentDescription(BACK).performClick()
            waitForIdle()
        }
        awaitNode(home)
        awaitGone(hasContentDescription(BACK))
    }

    private companion object {
        const val TIMEOUT = 10_000L
        const val EMPTY_OVERVIEW = "Пока нет ни одной категории кешбэка"
        const val NEW_RULE = "Новое правило"
        const val CONFIRMATION = "Проверьте категории"
        const val FROM_SCREENSHOTS = "Из скриншотов"
        const val NOTHING_RECOGNISED = "Ничего не распознано"
        const val ENTER_BY_HAND = "Ввести вручную"
        const val LEAVE_TITLE = "Выйти без сохранения?"
        const val BACK = "Назад"
        const val TAXI_ROW = "Такси, Альфа, 5%"
        const val DELETE_TAXI = "Удалить правило «Такси»"
        val ODD_BANKS = listOf("null", "50%/#1?")
    }
}

/**
 * Runs [block] on an empty [ComponentActivity] like `runAndroidComposeUiTest`, but hands the test its
 * [ActivityScenario], so it can move the Activity through its lifecycle.
 */
@OptIn(ExperimentalTestApi::class)
private fun runAppTest(block: AndroidComposeUiTest<ComponentActivity>.(ActivityScenario<ComponentActivity>) -> Unit) {
    var scenario: ActivityScenario<ComponentActivity>? = null
    val environment = AndroidComposeUiTestEnvironment {
        var activity: ComponentActivity? = null
        checkNotNull(scenario) { "the Activity is not launched" }.onActivity { activity = it }
        activity
    }
    environment.runTest {
        val launched = ActivityScenario.launch(ComponentActivity::class.java)
        scenario = launched
        try {
            block(launched)
        } finally {
            launched.close()
        }
    }
}

/** System back: the Activity's back dispatcher, which Android system back and the back key feed. */
@OptIn(ExperimentalTestApi::class)
private fun AndroidComposeUiTest<ComponentActivity>.systemBack() {
    runOnUiThread { checkNotNull(activity).onBackPressedDispatcher.onBackPressed() }
    waitForIdle()
}

/**
 * Two clicks on the node in one main-thread block, so both reach its click handler before the app
 * can recompose or the navigation can settle in between. Injected touch taps are not used: on
 * Android the second tap does not reliably reach the same handler, so they would not catch a
 * missing guard.
 */
@OptIn(ExperimentalTestApi::class)
private fun AndroidComposeUiTest<*>.doubleClick(node: SemanticsNodeInteraction) {
    val onClick = checkNotNull(node.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
    runOnUiThread {
        onClick()
        onClick()
    }
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
private fun AndroidComposeUiTest<*>.count(matcher: SemanticsMatcher): Int =
    onAllNodes(matcher).fetchSemanticsNodes().size

@OptIn(ExperimentalTestApi::class)
private fun AndroidComposeUiTest<*>.awaitNode(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) > 0 }

@OptIn(ExperimentalTestApi::class)
private fun AndroidComposeUiTest<*>.awaitSingle(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) == 1 }

@OptIn(ExperimentalTestApi::class)
private fun AndroidComposeUiTest<*>.awaitGone(matcher: SemanticsMatcher) =
    waitUntil(timeoutMillis = 10_000) { count(matcher) == 0 }
