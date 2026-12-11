package ws.karmanov.mycashback.ocr

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import java.io.FileInputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The engine's session lifecycle and cancellation, on the bundled models. */
@RunWith(AndroidJUnit4::class)
class PaddleEngineTest {

    @Test
    fun sessionsAreCreatedLazilyReusedReleasedAndRecreated() = runBlocking {
        val engine = bundledEngine()
        assertFalse(engine.isLoaded, "nothing is loaded before the first recognition")
        assertEquals(0, engine.sessionsCreated)

        engine.page(realScreenshot("rows-dark"))
        assertTrue(engine.isLoaded)
        assertEquals(1, engine.sessionsCreated)

        engine.page(realScreenshot("tiles-2col"))
        assertEquals(1, engine.sessionsCreated, "the sessions are reused")

        engine.release()
        assertFalse(engine.isLoaded)
        engine.release() // releasing twice is harmless

        engine.page(realScreenshot("rows-dark"))
        assertTrue(engine.isLoaded)
        assertEquals(2, engine.sessionsCreated, "recreated after release")
        engine.release()
    }

    @Test
    fun aReleaseDuringARecognitionWaitsForItsEnd() = runBlocking {
        val engine = bundledEngine()
        engine.page(realScreenshot("rows-dark"))
        val runsBefore = engine.modelRuns
        val recognition = async(Dispatchers.Default) { engine.recognise { FileInputStream(stackedScreenshot("rows-selectable", 3)) } }
        withTimeout(60_000) { while (engine.modelRuns == runsBefore) delay(5) }
        engine.release()
        assertTrue(engine.isLoaded, "the running recognition keeps its sessions")
        assertIs<RecognitionResult.Page>(recognition.await())
        assertFalse(engine.isLoaded, "released once the recognition ended")
    }

    @Test
    fun cancellationStopsTheRun() = runBlocking {
        val engine = bundledEngine()
        val file = stackedScreenshot("rows-selectable", 5)

        // The model runs of one whole recognition of this image.
        val start = engine.modelRuns
        timed("full run of the stacked image") { engine.page(file) }
        val fullRuns = engine.modelRuns - start
        Log.i(OCR_TAG, "a full run of the stacked image takes $fullRuns model runs")

        val runsBefore = engine.modelRuns
        var finished = false
        val job = launch(Dispatchers.Default) {
            engine.recognise { FileInputStream(file) }
            finished = true
        }
        withTimeout(60_000) { while (engine.modelRuns == runsBefore) delay(1) }
        timed("cancel and join") { job.cancelAndJoin() }
        val runsAfterCancel = engine.modelRuns
        delay(500)
        assertTrue(job.isCancelled)
        assertFalse(finished, "the recognition did not complete")
        assertEquals(runsAfterCancel, engine.modelRuns, "no model run starts after the cancellation")
        assertTrue(runsAfterCancel - runsBefore < fullRuns, "stopped early: ${runsAfterCancel - runsBefore} of $fullRuns runs")

        // The engine is still usable.
        engine.page(realScreenshot("rows-dark"))
        engine.release()
    }
}
