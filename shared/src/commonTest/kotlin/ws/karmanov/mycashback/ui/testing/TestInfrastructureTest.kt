package ws.karmanov.mycashback.ui.testing

import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.todayIn
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.RuleSource
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.StoredRule
import ws.karmanov.mycashback.ui.app.SystemAppClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock

class TestInfrastructureTest {
    @Test
    fun realPagesFeedTheImport() {
        for (shot in REAL_SHOTS) {
            for (engine in REAL_ENGINES) {
                val pages = realPages(shot, engine)
                assertEquals(1, pages.size, "$shot.$engine")
                assertTrue(pages.single().lines.isNotEmpty(), "$shot.$engine")
            }
        }
        val entries = CashbackImport.entries(realPages("rows-dark", "vision"))
        assertTrue(entries.isNotEmpty())
    }

    @Test
    fun testStoreSavesAndReadsAManualRule() = runTest {
        val store = testStore()
        val month = YearMonth(2026, 12)
        val percent = assertNotNull(Percent.parse("5"))

        val saved = store.saveManualRule("Альфа", month, month, CategoryChoice.Known("taxi"), percent, upTo = false)
        val id = assertIs<StoreResult.Ok<RuleId>>(saved).value

        val rule = assertIs<StoreResult.Ok<StoredRule>>(store.rule(id)).value
        assertEquals("Альфа", rule.bank.name)
        assertEquals(month, rule.month)
        assertEquals("taxi", rule.categoryId)
        assertEquals(percent, rule.percent)
        assertEquals(RuleSource.MANUAL, rule.source)
    }

    @Test
    fun fakeClockReturnsTheDateItWasSetTo() {
        val clock = FakeClock(LocalDate(2026, 12, 11))
        assertEquals(LocalDate(2026, 12, 11), clock.today())

        clock.date = LocalDate(2027, 1, 1)
        assertEquals(LocalDate(2027, 1, 1), clock.today())
    }

    @Test
    fun systemClockIsTheDeviceDate() {
        // Read the reference on both sides, so a run across midnight still compares equal dates.
        val before = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val today = SystemAppClock.today()
        val after = Clock.System.todayIn(TimeZone.currentSystemDefault())
        assertTrue(today == before || today == after, "$today is neither $before nor $after")
    }
}
