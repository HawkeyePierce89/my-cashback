@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.importing.ImportedEntry
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.testing.assertMatchesRealImport
import ws.karmanov.mycashback.ui.testing.realPages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImportSessionTest {
    private val prefill = AddPrefill("Альфа", YearMonth(2026, 12))

    private class Fixture(val source: FakeScreenshotSource, val pending: PendingImports, val session: ImportSession) {
        val state: ImportState get() = session.state.value
    }

    private fun TestScope.fixture(source: FakeScreenshotSource = FakeScreenshotSource()): Fixture {
        val pending = PendingImports()
        val session = ImportSession(source, pending, backgroundScope)
        runCurrent()
        return Fixture(source, pending, session)
    }

    /** The state of [f]: a confirmation, and the entries kept for it. */
    private fun confirmed(f: Fixture, expectedPrefill: AddPrefill = prefill): List<ImportedEntry> {
        val finished = assertIs<ImportState.Finished>(f.state)
        assertEquals(expectedPrefill, finished.prefill)
        val confirm = assertIs<ImportOutcome.Confirm>(finished.outcome)
        return f.pending[confirm.importId]!!
    }

    private fun failed(reason: ScreenshotFailure) =
        ImportState.Finished(ImportOutcome.Failed(UiMessage.ScreenshotFailed(reason)), AddPrefill())

    @Test
    fun recognisesThreeScreenshotsOneByOneWithProgress() = runTest {
        val pages = listOf("rows-dark", "tiles-2col", "rows-selectable").map { realPages(it, "vision").single() }
        val shots = pages.mapIndexed { i, page -> FakeScreenshot("shot-$i", page) }
        val holds = shots.map { CompletableDeferred<Unit>() }
        val f = fixture()
        shots.zip(holds).forEach { (shot, hold) -> f.source.hold(shot, hold) }
        f.source.queuePick(PickResult.Picked(shots))
        val states = mutableListOf<ImportState>()
        backgroundScope.launch { f.session.state.toList(states) }
        runCurrent()

        f.session.pick(prefill)
        runCurrent()
        assertEquals(ImportState.Recognising(0, 3), f.state)
        assertEquals(listOf(MAX_SCREENSHOTS), f.source.pickLimits)

        holds[0].complete(Unit)
        runCurrent()
        assertEquals(ImportState.Recognising(1, 3), f.state)
        holds[1].complete(Unit)
        runCurrent()
        assertEquals(ImportState.Recognising(2, 3), f.state)
        holds[2].complete(Unit)
        runCurrent()

        assertEquals(CashbackImport.entries(pages), confirmed(f))
        assertEquals<List<Screenshot>>(shots, f.source.recognised)
        assertEquals(
            listOf(
                ImportState.Idle,
                ImportState.Picking,
                ImportState.Recognising(0, 3),
                ImportState.Recognising(1, 3),
                ImportState.Recognising(2, 3),
            ),
            states.dropLast(1),
        )

        f.session.consume()
        assertEquals(ImportState.Idle, f.state)
    }

    @Test
    fun cancelDuringTheSecondScreenshotStopsWithoutAConfirmation() = runTest {
        val shots = List(3) { FakeScreenshot("shot-$it", realPages("rows-dark", "paddle").single()) }
        val hold = CompletableDeferred<Unit>()
        val f = fixture()
        f.source.hold(shots[1], hold)
        f.source.queuePick(PickResult.Picked(shots))

        f.session.pick(prefill)
        runCurrent()
        assertEquals(ImportState.Recognising(1, 3), f.state)

        f.session.cancel()
        assertEquals(ImportState.Idle, f.state)
        hold.complete(Unit)
        runCurrent()

        assertEquals(ImportState.Idle, f.state)
        assertEquals<List<Screenshot>>(shots.take(2), f.source.recognised, "no further recognise call")
        // Nothing was kept: the next import gets the first id.
        assertEquals(1L, f.pending.put(emptyList()))
    }

    @Test
    fun aFailedScreenshotFinishesWithItsReason() = runTest {
        val shots = List(2) { FakeScreenshot("shot-$it", realPages("rows-dark", "paddle").single()) }
        val f = fixture()
        f.source.answer(shots[0], RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE))
        f.source.queuePick(PickResult.Picked(shots))

        f.session.pick(AddPrefill())
        runCurrent()
        assertEquals(failed(ScreenshotFailure.IMAGE_UNREADABLE), f.state)
        assertEquals<List<Screenshot>>(shots.take(1), f.source.recognised, "the import stops at the first failure")

        f.session.consume()
        f.source.answer(shots[0], RecognitionResult.Failed(ScreenshotFailure.RECOGNITION_FAILED))
        f.source.queuePick(PickResult.Picked(shots))
        f.session.pick(AddPrefill())
        runCurrent()
        assertEquals(failed(ScreenshotFailure.RECOGNITION_FAILED), f.state)
    }

    @Test
    fun anExceptionIsARecognitionFailure() = runTest {
        val shot = FakeScreenshot("shot")
        val f = fixture()
        f.source.answerFailure(shot, IllegalStateException("engine crashed (test)"))
        f.source.queuePick(PickResult.Picked(listOf(shot)))
        f.session.pick(AddPrefill())
        runCurrent()
        assertEquals(failed(ScreenshotFailure.RECOGNITION_FAILED), f.state)

        f.session.consume()
        f.source.queuePickFailure(IllegalStateException("picker crashed (test)"))
        f.session.pick(AddPrefill())
        runCurrent()
        assertEquals(failed(ScreenshotFailure.RECOGNITION_FAILED), f.state)
    }

    @Test
    fun anEmptyParseResultIsNothingRecognised() = runTest {
        val f = fixture()
        f.source.queuePick(PickResult.Picked(listOf(FakeScreenshot("blank"))))
        f.session.pick(prefill)
        runCurrent()

        assertEquals(ImportState.Finished(ImportOutcome.NothingRecognised, prefill), f.state)
        assertEquals(1L, f.pending.put(emptyList()), "nothing was kept")
    }

    @Test
    fun aMultiScreenshotImportCombinesTheEntriesOfEveryScreenshot() = runTest {
        for (engine in listOf("vision", "paddle")) {
            val dark = realPages("rows-dark", engine)
            val tiles = realPages("tiles-2col", engine)
            val f = fixture(FakeScreenshotSource.ofPages(dark + tiles))
            f.session.pick(prefill)
            runCurrent()

            val entries = confirmed(f)
            assertEquals(CashbackImport.entries(dark + tiles), entries, engine)
            // Every entry of each screenshot is in the combined import, the first screenshot's first.
            val darkEntries = CashbackImport.entries(dark)
            assertMatchesRealImport("rows-dark", entries.take(darkEntries.size), "rows-dark.$engine")
            val identity = { e: ImportedEntry -> (e.categoryId ?: e.key) to e.percent }
            assertTrue(entries.map(identity).containsAll(CashbackImport.entries(tiles).map(identity)), engine)
        }
    }

    @Test
    fun tooManyScreenshotsAreRejectedBeforeAnyRecognitionAndCanBePickedAgain() = runTest {
        // A fallback picker that ignores the limit.
        val eleven = List(11) { FakeScreenshot("shot-$it", realPages("rows-dark", "vision").single()) }
        val f = fixture()
        f.source.queuePick(PickResult.Picked(eleven))
        f.source.queuePick(PickResult.Picked(eleven.take(3)))

        f.session.pick(prefill)
        runCurrent()
        assertEquals(ImportState.TooMany(selected = 11, limit = MAX_SCREENSHOTS), f.state)
        assertEquals(emptyList(), f.source.recognised)

        f.session.pickAgain()
        runCurrent()
        assertEquals<List<Screenshot>>(eleven.take(3), f.source.recognised)
        assertEquals(CashbackImport.entries(realPages("rows-dark", "vision")), confirmed(f), "the prefill is kept")
        assertEquals(listOf(MAX_SCREENSHOTS, MAX_SCREENSHOTS), f.source.pickLimits)
    }

    @Test
    fun cancelOnTooManyReturnsToIdle() = runTest {
        val f = fixture()
        f.source.queuePick(PickResult.Picked(List(11) { FakeScreenshot("shot-$it") }))
        f.session.pick(prefill)
        runCurrent()
        assertIs<ImportState.TooMany>(f.state)

        f.session.cancel()
        assertEquals(ImportState.Idle, f.state)
        assertEquals(1, f.source.picksMade)
        assertEquals(emptyList(), f.source.recognised)
    }

    @Test
    fun aCancelledPickerReturnsToIdle() = runTest {
        val f = fixture()
        f.session.pick(prefill)
        runCurrent()
        assertEquals(ImportState.Idle, f.state)

        // An empty selection is a cancel too.
        f.source.queuePick(PickResult.Picked(emptyList()))
        f.session.pick(prefill)
        runCurrent()
        assertEquals(ImportState.Idle, f.state)
        assertEquals(2, f.source.picksMade)
    }

    @Test
    fun pickRunsOnlyFromIdle() = runTest {
        val hold = CompletableDeferred<Unit>()
        val f = fixture()
        f.source.queuePick(PickResult.Cancelled, hold)
        f.session.pick(prefill)
        runCurrent()
        assertEquals(ImportState.Picking, f.state)

        f.session.pick(prefill)
        f.session.pickAgain()
        f.session.consume()
        runCurrent()
        assertEquals(1, f.source.picksMade)
        assertEquals(ImportState.Picking, f.state)

        hold.complete(Unit)
        runCurrent()
        assertEquals(ImportState.Idle, f.state)
    }

    @Test
    fun cancelWhilePickingIgnoresTheLatePickerResult() = runTest {
        val hold = CompletableDeferred<Unit>()
        val f = fixture()
        f.source.queuePick(PickResult.Picked(listOf(FakeScreenshot("late", realPages("rows-dark", "vision").single()))), hold)
        f.session.pick(prefill)
        runCurrent()

        f.session.cancel()
        hold.complete(Unit)
        runCurrent()
        assertEquals(ImportState.Idle, f.state)
        assertEquals(emptyList(), f.source.recognised)
    }

    @Test
    fun aDeliveredListFollowsTheSamePath() = runTest {
        val pages = realPages("rows-dark", "paddle")
        val f = fixture()
        val hold = CompletableDeferred<Unit>()
        val delivered = screenshotsOf(pages)
        f.source.hold(delivered.single() as FakeScreenshot, hold)

        f.source.deliver(delivered)
        runCurrent()
        assertEquals(ImportState.Recognising(0, 1), f.state)
        hold.complete(Unit)
        runCurrent()
        assertEquals(CashbackImport.entries(pages), confirmed(f, AddPrefill()))
        assertEquals(0, f.source.picksMade)

        f.session.consume()
        f.source.deliver(listOf(FakeScreenshot("blank")))
        runCurrent()
        assertEquals(ImportState.Finished(ImportOutcome.NothingRecognised, AddPrefill()), f.state)
    }

    @Test
    fun aDeliveredListWaitsWhileAnotherImportRuns() = runTest {
        val pickHold = CompletableDeferred<Unit>()
        val picked = FakeScreenshot("picked", realPages("tiles-2col", "vision").single())
        val delivered = FakeScreenshot("delivered", realPages("rows-dark", "vision").single())
        val f = fixture()
        f.source.queuePick(PickResult.Picked(listOf(picked)), pickHold)

        f.session.pick(prefill)
        runCurrent()
        f.source.deliver(listOf(delivered))
        runCurrent()
        assertEquals(ImportState.Picking, f.state)
        assertEquals(emptyList(), f.source.recognised)

        pickHold.complete(Unit)
        runCurrent()
        assertEquals(CashbackImport.entries(listOf(picked.page)), confirmed(f))
        assertEquals(listOf<Screenshot>(picked), f.source.recognised, "the delivery waits for the consume")

        f.session.consume()
        runCurrent()
        assertEquals(CashbackImport.entries(listOf(delivered.page)), confirmed(f, AddPrefill()))
        assertEquals(listOf<Screenshot>(picked, delivered), f.source.recognised)
    }

    @Test
    fun aDeliveryWaitingBehindACancelledImportStartsAfterTheCancel() = runTest {
        val hold = CompletableDeferred<Unit>()
        val first = FakeScreenshot("first")
        val delivered = FakeScreenshot("delivered", realPages("rows-dark", "vision").single())
        val f = fixture()
        f.source.hold(first, hold)
        f.source.queuePick(PickResult.Picked(listOf(first)))
        f.session.pick(prefill)
        runCurrent()
        f.source.deliver(listOf(delivered))
        runCurrent()
        assertEquals(ImportState.Recognising(0, 1), f.state)

        f.session.cancel()
        runCurrent()
        assertEquals(CashbackImport.entries(listOf(delivered.page)), confirmed(f, AddPrefill()))
    }

    @Test
    fun aDeliveredListAboveTheLimitIsTooMany() = runTest {
        val f = fixture()
        f.source.deliver(List(12) { FakeScreenshot("shot-$it") })
        runCurrent()
        assertEquals(ImportState.TooMany(12, MAX_SCREENSHOTS), f.state)
        assertEquals(emptyList(), f.source.recognised)

        // An empty delivery has nothing to import.
        f.session.cancel()
        f.source.deliver(emptyList())
        runCurrent()
        assertEquals(ImportState.Idle, f.state)
    }

    @Test
    fun aFailingDeliveryStreamIsReportedOnce() = runTest {
        val picks = FakeScreenshotSource()
        val source = object : ScreenshotSource by picks {
            override val delivered: Flow<List<Screenshot>> = flow { throw IllegalStateException("inbox broke (test)") }
        }
        val pending = PendingImports()
        val session = ImportSession(source, pending, backgroundScope)
        runCurrent()
        assertEquals(failed(ScreenshotFailure.RECOGNITION_FAILED), session.state.value)

        session.consume()
        runCurrent()
        assertEquals(ImportState.Idle, session.state.value, "the failure is not repeated")
        assertEquals(0, picks.picksMade)
    }

    @Test
    fun cancelDoesNothingOnceFinished() = runTest {
        val f = fixture()
        f.source.queuePick(PickResult.Picked(listOf(FakeScreenshot("blank"))))
        f.session.pick(prefill)
        runCurrent()
        val finished = ImportState.Finished(ImportOutcome.NothingRecognised, prefill)
        assertEquals(finished, f.state)

        f.session.cancel()
        f.session.pick(prefill)
        f.session.pickAgain()
        runCurrent()
        assertEquals(finished, f.state, "only consume leaves a finished import")
        assertEquals(1, f.source.picksMade)
    }

    @Test
    fun consumeAndCancelDoNothingWhenIdle() = runTest {
        val f = fixture()
        f.session.consume()
        f.session.cancel()
        f.session.pickAgain()
        runCurrent()
        assertEquals(ImportState.Idle, f.state)
        assertEquals(0, f.source.picksMade)
        assertNull(f.pending[1L])
    }
}
