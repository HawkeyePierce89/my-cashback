package ws.karmanov.mycashback.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The app shell on the iOS simulator: the start screen, resources, navigation and the foreground hook. */
@OptIn(ExperimentalTestApi::class)
class AppShellUiTest {
    private val november = YearMonth(2026, 11)
    private val december = YearMonth(2026, 12)
    private val clock = FakeClock(LocalDate(2026, 12, 11))
    private val store: CashbackStore = createCashbackStore(::inMemoryDriver, Dispatchers.Default)

    private fun container() = AppContainer(store, clock, screenshotSource = null)

    private fun saveRule(bank: String, month: YearMonth, current: YearMonth) = runBlocking {
        val result = store.saveManualRule(bank, month, current, CategoryChoice.Known("taxi"), Percent.parse("5")!!, upTo = false)
        assertIs<StoreResult.Ok<*>>(result)
    }

    @Test
    fun theAppStartsOnTheOverviewWithTextFromResources() = runComposeUiTest {
        setContent { App(container()) }

        // The month name comes from the string array in strings.xml.
        onNodeWithText("Декабрь 2026").assertIsDisplayed()
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithTextCount("Пока нет ни одной категории кешбэка") == 1
        }
        onNodeWithText("Пока нет ни одной категории кешбэка").assertIsDisplayed()
    }

    @Test
    fun theBanksListOpensAndTheBackArrowReturnsToTheOverview() = runComposeUiTest {
        saveRule("Альфа", december, december)
        setContent { App(container()) }

        onNodeWithContentDescription("Банки").performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTextCount("Альфа") == 1 }
        onNodeWithText("Банки").assertIsDisplayed()
        onNodeWithText("Альфа").assertIsDisplayed()

        onNodeWithContentDescription("Назад").performClick()
        waitForIdle()
        onNodeWithText("Декабрь 2026").assertIsDisplayed()
        assertEquals(0, onAllNodesWithContentDescriptionCount("Назад"), "the overview has no back arrow")
    }

    @Test
    fun theForegroundHookDeletesThePastMonthsWithTheFakeClock() = runComposeUiTest {
        clock.date = LocalDate(2026, 11, 30)
        saveRule("Альфа", november, november)
        // The app comes up on the next day, in a new month.
        clock.date = LocalDate(2026, 12, 1)
        val container = container()
        setContent { App(container) }

        waitUntil(timeoutMillis = 10_000) { container.session.cleanedMonth.value == december }
        assertEquals(december, container.session.currentMonth.value)
        val bank = runBlocking { store.banks().first().single() }
        assertTrue(runBlocking { store.bankRules(bank.id, november).first() }.isEmpty(), "November's rules are deleted")
        onNodeWithText("Декабрь 2026").assertIsDisplayed()
    }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.onAllNodesWithTextCount(text: String): Int =
    onAllNodes(hasText(text)).fetchSemanticsNodes().size

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.onAllNodesWithContentDescriptionCount(description: String): Int =
    onAllNodes(hasContentDescription(description)).fetchSemanticsNodes().size
