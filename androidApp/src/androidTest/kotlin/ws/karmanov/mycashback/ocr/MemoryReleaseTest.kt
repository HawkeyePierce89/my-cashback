package ws.karmanov.mycashback.ocr

import android.content.ComponentCallbacks2
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import ws.karmanov.mycashback.MyCashbackApplication
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.ScreenshotSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Memory pressure through the application wiring: the real [MyCashbackApplication], its container's
 * screenshot source and the engine behind it. A notification that should free the models closes the
 * sessions, at once when idle and only after the running recognition otherwise; the next
 * recognition loads them again and still reads the expected entries.
 */
@RunWith(AndroidJUnit4::class)
class MemoryReleaseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as MyCashbackApplication
    private val source: ScreenshotSource = checkNotNull(app.container.screenshotSource) { "the app has a screenshot source" }
    private val engine: PaddleOcrEngine = app.ocrEngine

    /** Delivers a memory notification as the system does, on the main thread. */
    private fun notify(block: MyCashbackApplication.() -> Unit) = instrumentation.runOnMainSync { app.block() }

    private suspend fun recognise(uri: Uri): OcrPage = assertIs<RecognitionResult.Page>(source.recognise(UriScreenshot(uri))).page

    /** Recognises [SHOT] through the app's source and checks its entries. */
    private suspend fun recogniseShot(where: String) {
        val page = recognise(screenshotUri(SHOT))
        assertMatchesExpected(SHOT, CashbackImport.entries(listOf(page)), page, where)
    }

    @Test
    fun pressureFreesTheModelsAndTheNextRecognitionLoadsThemAgain() = runBlocking {
        recogniseShot("first recognition")
        assertTrue(engine.isLoaded)

        @Suppress("DEPRECATION")
        val releasing = listOf<Pair<String, MyCashbackApplication.() -> Unit>>(
            "TRIM_MEMORY_RUNNING_LOW" to { onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) },
            "TRIM_MEMORY_RUNNING_CRITICAL" to { onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) },
            "TRIM_MEMORY_BACKGROUND" to { onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) },
            "onLowMemory" to { onLowMemory() },
        )
        for ((name, notification) in releasing) {
            notify(notification)
            assertFalse(engine.isLoaded, "$name frees the sessions")
            recogniseShot("after $name")
            assertTrue(engine.isLoaded, "recreated lazily after $name")
        }

        @Suppress("DEPRECATION")
        notify { onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) }
        assertTrue(engine.isLoaded, "TRIM_MEMORY_RUNNING_MODERATE keeps the sessions")
        notify { onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) }
        assertTrue(engine.isLoaded, "TRIM_MEMORY_UI_HIDDEN keeps the sessions")
    }

    @Test
    fun pressureDuringARecognitionFreesTheModelsWhenItEnds() = runBlocking {
        val shot = "rows-selectable"
        val copies = 5
        val single = recognise(screenshotUri(shot))
        assertTrue(engine.isLoaded)
        val stacked = stackedScreenshot(shot, copies)
        try {
            val running = async(Dispatchers.Default) { recognise(Uri.fromFile(stacked)) }
            withTimeout(10_000) {
                while (engine.activeRecognitions == 0) delay(5)
            }
            assertEquals(1, engine.activeRecognitions)

            @Suppress("DEPRECATION")
            notify { onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) }
            val stillRunning = engine.activeRecognitions
            assertTrue(engine.isLoaded, "the sessions stay while the recognition uses them")
            assertEquals(1, stillRunning, "the notification arrived during the recognition")

            val page = withTimeout(60_000) { running.await() }
            assertEquals(0, engine.activeRecognitions)
            assertFalse(engine.isLoaded, "freed once the recognition ended")
            Log.i(OCR_TAG, "$shot × $copies under memory pressure: ${page.lines.size} lines")
            assertEquals(single.lines.size * copies, page.lines.size, "every line once per copy")
            assertMatchesExpected(shot, CashbackImport.entries(listOf(page)), page, "$shot × $copies")
        } finally {
            stacked.delete()
        }
    }

    private companion object {
        const val SHOT = "rows-dark"
    }
}
