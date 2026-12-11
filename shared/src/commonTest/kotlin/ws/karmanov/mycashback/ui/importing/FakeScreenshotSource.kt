package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import ws.karmanov.mycashback.core.parser.OcrPage

/** A [ScreenshotSource] that returns [result] from every pick and delivers what the test [deliver]s. */
class FakeScreenshotSource(var result: ScreenshotResult = ScreenshotResult.Cancelled) : ScreenshotSource {
    /** Thrown by [pickScreenshots] instead of returning [result], when set. */
    var failure: Exception? = null

    /** How many times the user was asked to pick. */
    var picks: Int = 0
        private set

    private val delivered = MutableSharedFlow<List<OcrPage>>(extraBufferCapacity = 16)

    override suspend fun pickScreenshots(): ScreenshotResult {
        picks++
        failure?.let { throw it }
        return result
    }

    override val deliveredPages: Flow<List<OcrPage>> = delivered

    /** Delivers [pages] as one import from outside the app. */
    fun deliver(pages: List<OcrPage>) {
        check(delivered.tryEmit(pages)) { "delivery buffer full" }
    }
}
