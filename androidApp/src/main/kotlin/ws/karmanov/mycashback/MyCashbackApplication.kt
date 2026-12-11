package ws.karmanov.mycashback

import android.app.Application
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ocr.ActivityPickerBridge
import ws.karmanov.mycashback.ocr.AndroidScreenshotSource
import ws.karmanov.mycashback.ocr.AssetOcrModels
import ws.karmanov.mycashback.ocr.MemoryPressure
import ws.karmanov.mycashback.ocr.PaddleOcrEngine
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.app.SystemAppClock
import ws.karmanov.mycashback.ui.importing.ScreenshotInbox

/**
 * Holds the one [AppContainer] of the process, so every Activity instance shares one store, one
 * session, the import and the pending imports, and a recreated Activity keeps them. It also frees
 * the OCR models when the system runs low on memory.
 */
class MyCashbackApplication : Application() {
    /** Screenshots delivered from outside the app (the share target adds a producer). */
    val screenshotInbox: ScreenshotInbox = ScreenshotInbox()

    /**
     * The photo picker; each [MainActivity] registers its launcher with it. A pick that came back
     * to a restarted process is imported as a delivery.
     */
    val pickerBridge: ActivityPickerBridge = ActivityPickerBridge(onUnclaimed = screenshotInbox::offer)

    private val engineHolder = lazy { PaddleOcrEngine(AssetOcrModels(assets)) }

    /** The on-device OCR. Its models load on the first recognition, not at startup. */
    val ocrEngine: PaddleOcrEngine by engineHolder

    // Only captures the application context; the database is opened by the first read, on the
    // store dispatcher, and the models by the first recognition. Nothing heavy happens at startup.
    val container: AppContainer by lazy {
        AppContainer(
            store = createCashbackStore(this),
            clock = SystemAppClock,
            screenshotSource = AndroidScreenshotSource(pickerBridge, ocrEngine, contentResolver, screenshotInbox),
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (MemoryPressure.shouldRelease(level)) releaseOcrModels()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        releaseOcrModels()
    }

    /** Frees the model sessions, at once or when the running recognition ends. */
    private fun releaseOcrModels() {
        // An engine that was never used has nothing to free.
        if (engineHolder.isInitialized()) ocrEngine.release()
    }
}
