@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.app.DAY_CHANGE_CHECK_MILLIS
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.testing.FailingDriver
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.HeldDispatcher
import ws.karmanov.mycashback.ui.testing.inMemoryDriver
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppSessionTest {
    private suspend fun CashbackStore.save(month: YearMonth, current: YearMonth): RuleId {
        val result = saveManualRule("Альфа", month, current, CategoryChoice.Known("taxi"), Percent.parse("5")!!, upTo = false)
        return assertIs<StoreResult.Ok<RuleId>>(result).value
    }

    private suspend fun CashbackStore.assertGone(id: RuleId) {
        val result = assertIs<StoreResult.Err>(rule(id))
        assertEquals(StoreError.RuleNotFound(id), result.error)
    }

    private suspend fun CashbackStore.assertKept(id: RuleId) {
        assertIs<StoreResult.Ok<*>>(rule(id))
    }

    private fun TestScope.collectMessages(session: AppSession): List<UiMessage> {
        val messages = mutableListOf<UiMessage>()
        backgroundScope.launch { session.messages.toList(messages) }
        return messages
    }

    private fun crossesBoundaryAndCleans(before: LocalDate, after: LocalDate) = runTest {
        val store = testStore()
        val clock = FakeClock(before)
        val session = AppSession(store, clock, backgroundScope)
        val old = YearMonth(before.year, before.month)
        val new = YearMonth(after.year, after.month)
        val oldRule = store.save(old, old)
        val newRule = store.save(new, old)

        session.onForeground()
        runCurrent()
        assertEquals(old, session.currentMonth.value)
        assertEquals(old, session.cleanedMonth.value)
        store.assertKept(oldRule)

        clock.date = after
        session.onForeground()
        runCurrent()
        assertEquals(after, session.today.value)
        assertEquals(new, session.currentMonth.value)
        assertEquals(new, session.cleanedMonth.value)
        store.assertGone(oldRule)
        store.assertKept(newRule)
    }

    @Test
    fun cleansOnStartAndAgainAfterAMonthBoundary() =
        crossesBoundaryAndCleans(LocalDate(2026, 11, 30), LocalDate(2026, 12, 1))

    @Test
    fun cleansOnStartAndAgainAfterAYearBoundary() =
        crossesBoundaryAndCleans(LocalDate(2026, 12, 31), LocalDate(2027, 1, 1))

    @Test
    fun startDeletesRulesOfMonthsBeforeToday() = runTest {
        val store = testStore()
        val november = YearMonth(2026, 11)
        val oldRule = store.save(november, november)
        val clock = FakeClock(LocalDate(2026, 12, 11))
        val session = AppSession(store, clock, backgroundScope)
        assertNull(session.cleanedMonth.value)

        session.onForeground()
        runCurrent()

        assertEquals(YearMonth(2026, 12), session.cleanedMonth.value)
        store.assertGone(oldRule)
    }

    @Test
    fun currentMonthIsPublishedBeforeTheCleanupRuns() = runTest {
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val clock = FakeClock(LocalDate(2026, 11, 30))
        val session = AppSession(store, clock, backgroundScope)
        val november = YearMonth(2026, 11)
        val december = YearMonth(2026, 12)
        val oldRule = store.save(november, november)
        session.onForeground()
        runCurrent()
        assertEquals(november, session.cleanedMonth.value)

        dispatcher.hold()
        clock.date = LocalDate(2026, 12, 1)
        session.onForeground()
        runCurrent()
        assertTrue(dispatcher.heldCount > 0, "the deletion waits on the held store dispatcher")
        assertEquals(LocalDate(2026, 12, 1), session.today.value)
        assertEquals(december, session.currentMonth.value)
        assertEquals(november, session.cleanedMonth.value)

        dispatcher.release()
        runCurrent()
        assertEquals(december, session.cleanedMonth.value)
        store.assertGone(oldRule)
    }

    @Test
    fun failedCleanupReportsAndLeavesCleanedMonthUnchanged() = runTest {
        lateinit var driver: FailingDriver
        val store = testStore(openDriver = { FailingDriver(inMemoryDriver()).also { driver = it } })
        val clock = FakeClock(LocalDate(2026, 11, 30))
        val session = AppSession(store, clock, backgroundScope)
        val messages = collectMessages(session)
        session.onForeground()
        runCurrent()
        val november = YearMonth(2026, 11)
        assertEquals(november, session.cleanedMonth.value)

        driver.failing = true
        clock.date = LocalDate(2026, 12, 1)
        session.onForeground()
        runCurrent()
        assertEquals(listOf<UiMessage>(UiMessage.StorageFailure), messages)
        assertEquals(YearMonth(2026, 12), session.currentMonth.value)
        assertEquals(november, session.cleanedMonth.value)

        // The next foreground retries.
        driver.failing = false
        session.onForeground()
        runCurrent()
        assertEquals(YearMonth(2026, 12), session.cleanedMonth.value)
        assertEquals(1, messages.size)
    }

    @Test
    fun failureToOpenTheDatabaseIsReported() = runTest {
        val store = testStore(openDriver = { error("cannot open (test)") })
        val session = AppSession(store, FakeClock(LocalDate(2026, 12, 11)), backgroundScope)
        val messages = collectMessages(session)

        session.onForeground()
        runCurrent()

        assertEquals(listOf<UiMessage>(UiMessage.StorageFailure), messages)
        assertNull(session.cleanedMonth.value)
    }

    @Test
    fun repeatedForegroundOnTheSameDayChangesNothing() = runTest {
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val clock = FakeClock(LocalDate(2026, 12, 11))
        val session = AppSession(store, clock, backgroundScope)
        val messages = collectMessages(session)
        session.onForeground()
        runCurrent()
        val today = session.today.value
        val month = session.currentMonth.value
        val cleaned = session.cleanedMonth.value
        assertEquals(YearMonth(2026, 12), cleaned)

        dispatcher.hold()
        repeat(3) { session.onForeground() }
        runCurrent()

        assertEquals(0, dispatcher.heldCount, "no cleanup was started")
        assertEquals(today, session.today.value)
        assertEquals(month, session.currentMonth.value)
        assertEquals(cleaned, session.cleanedMonth.value)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun repeatedForegroundWhileTheCleanupRunsStartsNoSecondOne() = runTest {
        val dispatcher = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val store = testStore(dispatcher = dispatcher)
        val session = AppSession(store, FakeClock(LocalDate(2026, 12, 11)), backgroundScope)
        dispatcher.hold()

        session.onForeground()
        runCurrent()
        val held = dispatcher.heldCount
        session.onForeground()
        runCurrent()

        assertEquals(held, dispatcher.heldCount)
        dispatcher.release()
        runCurrent()
        assertEquals(YearMonth(2026, 12), session.cleanedMonth.value)
    }

    @Test
    fun theDayWatchNoticesMidnightIntoANewMonthWithinAMinute() = runTest {
        val store = testStore()
        val november = YearMonth(2026, 11)
        val december = YearMonth(2026, 12)
        val oldRule = store.save(november, november)
        val newRule = store.save(december, november)
        val clock = FakeClock(LocalDate(2026, 11, 30))
        val session = AppSession(store, clock, backgroundScope)
        session.onForeground()
        runCurrent()
        val watch = backgroundScope.launch { session.watchDayChange() }

        // The app stays open across midnight.
        clock.date = LocalDate(2026, 12, 1)
        advanceTimeBy(DAY_CHANGE_CHECK_MILLIS - 1)
        runCurrent()
        assertEquals(november, session.currentMonth.value, "not before the minute is up")
        store.assertKept(oldRule)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(LocalDate(2026, 12, 1), session.today.value)
        assertEquals(december, session.currentMonth.value)
        assertEquals(december, session.cleanedMonth.value)
        store.assertGone(oldRule)
        store.assertKept(newRule)

        // A day change within the month is noticed too.
        clock.date = LocalDate(2026, 12, 2)
        advanceTimeBy(DAY_CHANGE_CHECK_MILLIS)
        runCurrent()
        assertEquals(LocalDate(2026, 12, 2), session.today.value)

        // Once the watch stops (the app left the foreground), nothing is checked.
        watch.cancel()
        clock.date = LocalDate(2026, 12, 3)
        advanceTimeBy(10 * DAY_CHANGE_CHECK_MILLIS)
        runCurrent()
        assertEquals(LocalDate(2026, 12, 2), session.today.value)
    }
}
