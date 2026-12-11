@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppContainerTest {
    @Test
    fun holdsTheSessionOnItsClockAndStore() = runTest {
        val container = AppContainer(testStore(), FakeClock(LocalDate(2026, 12, 11)), null, backgroundScope)
        assertNull(container.screenshotSource)

        container.session.onForeground()
        runCurrent()

        assertEquals(YearMonth(2026, 12), container.session.currentMonth.value)
        assertEquals(YearMonth(2026, 12), container.session.cleanedMonth.value)
    }

    @Test
    fun overviewMonthRequestIsKeptUntilConsumed() = runTest {
        val container = AppContainer(testStore(), FakeClock(LocalDate(2026, 12, 11)), null, backgroundScope)
        assertNull(container.requestedOverviewMonth.value)

        container.requestOverviewMonth(YearMonth(2027, 1))
        assertEquals(YearMonth(2027, 1), container.requestedOverviewMonth.value)

        // Consuming an older request keeps the newer one.
        container.consumeOverviewMonthRequest(YearMonth(2026, 12))
        assertEquals(YearMonth(2027, 1), container.requestedOverviewMonth.value)

        container.consumeOverviewMonthRequest(YearMonth(2027, 1))
        assertNull(container.requestedOverviewMonth.value)
    }
}
