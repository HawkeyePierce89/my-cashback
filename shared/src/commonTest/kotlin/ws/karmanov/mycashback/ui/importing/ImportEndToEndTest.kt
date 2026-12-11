@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.testing.FakeClock
import ws.karmanov.mycashback.ui.testing.realPages
import ws.karmanov.mycashback.ui.testing.testStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Real screenshots through the whole import: a pick → [ImportSession] recognising each screenshot →
 * [CashbackImport.entries] → [ImportConfirmationHolder] → save → the overview of the month.
 */
class ImportEndToEndTest {
    private val december = YearMonth(2026, 12)

    @Test
    fun rowsSelectableVision() = importShot("rows-selectable", "vision")

    @Test
    fun rowsSelectablePaddle() = importShot("rows-selectable", "paddle")

    @Test
    fun tiles2colVision() = importShot("tiles-2col", "vision")

    @Test
    fun tiles2colPaddle() = importShot("tiles-2col", "paddle")

    /**
     * Imports [shot] read by [engine], unchecking one more recognised row, and checks that the
     * overview of the month holds exactly the checked categories for the bank.
     */
    private fun importShot(shot: String, engine: String) = runTest {
        val store = testStore()
        val clock = FakeClock(LocalDate(2026, 12, 10))
        val session = AppSession(store, clock, backgroundScope)
        session.onForeground()
        runCurrent()

        val pages = realPages(shot, engine)
        val pending = PendingImports()
        val source = FakeScreenshotSource.ofPages(pages)
        val importSession = ImportSession(source, pending, backgroundScope)
        importSession.pick(AddPrefill())
        runCurrent()
        val finished = assertIs<ImportState.Finished>(importSession.state.value, "$shot.$engine")
        val outcome = assertIs<ImportOutcome.Confirm>(finished.outcome, "$shot.$engine")
        assertEquals(pages.size, source.recognised.size, "$shot.$engine")
        importSession.consume()
        assertEquals(CashbackImport.entries(pages), pending[outcome.importId], "$shot.$engine")

        val holder = ImportConfirmationHolder(store, session, backgroundScope, pending, outcome.importId)
        val events = mutableListOf<ImportConfirmationEvent>()
        backgroundScope.launch { holder.events.toList(events) }
        runCurrent()

        val initial = holder.state.value.rows
        assertEquals(CashbackImport.entries(pages).map { it.selected }, initial.map { it.checked }, "$shot.$engine")
        val checkedAtStart = initial.filter { it.checked }
        assertTrue(checkedAtStart.size >= 2, "$shot.$engine: ${initial.size} rows")
        holder.toggleRow(checkedAtStart.last().id)
        holder.onBankChange("Тестбанк")
        runCurrent()
        assertEquals(december, holder.state.value.month.selected)

        val saved = holder.state.value.checkedRows
        holder.save()
        runCurrent()
        assertEquals(listOf<ImportConfirmationEvent>(ImportConfirmationEvent.Saved(december)), events, "$shot.$engine")

        val overview = store.overview(december).first()
        val titles = overview.groups
            .filter { group -> group.lines.any { it.bank.name == "Тестбанк" } }
            .map { it.title }
            .toSet()
        assertEquals(saved.map { it.category.displayName }.toSet(), titles, "$shot.$engine")
    }
}
