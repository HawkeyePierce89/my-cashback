package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.flow.Flow
import ws.karmanov.mycashback.core.parser.OcrPage

/**
 * Where screenshots for an import come from. Each platform implements it in a later stage; until
 * then the apps pass none, and the import entry point is hidden.
 */
interface ScreenshotSource {
    /** Lets the user pick one or more screenshots and returns their OCR pages. */
    suspend fun pickScreenshots(): ScreenshotResult

    /** Pages delivered from outside the app (the future share target), one list per import. */
    val deliveredPages: Flow<List<OcrPage>>
}

/** The outcome of [ScreenshotSource.pickScreenshots]. */
sealed interface ScreenshotResult {
    /** The recognised pages of the picked screenshots, one page per screenshot. */
    data class Pages(val pages: List<OcrPage>) : ScreenshotResult

    /** The user closed the picker without choosing anything. */
    data object Cancelled : ScreenshotResult

    /** The screenshots could not be turned into pages. */
    data class Failed(val reason: ScreenshotFailure) : ScreenshotResult
}

/** Why picking screenshots failed. An enum, so the UI can show its own message for each reason. */
enum class ScreenshotFailure {
    /** A picked file could not be read or decoded as an image. */
    IMAGE_UNREADABLE,

    /** Text recognition failed on a picked image. */
    RECOGNITION_FAILED,
}
