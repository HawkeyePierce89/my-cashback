package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.flow.Flow
import ws.karmanov.mycashback.core.parser.OcrPage

/**
 * One screenshot the user picked or shared: an opaque platform handle (a content URI on Android, an
 * item provider on iOS). Only the [ScreenshotSource] that produced it can read it.
 */
interface Screenshot

/**
 * Where screenshots for an import come from, and how their text is recognised: `AndroidScreenshotSource`
 * (the Photo Picker and PaddleOCR) and `IosScreenshotSource` (PHPicker and Vision). A container
 * without one hides the import entry point.
 *
 * Picked and delivered screenshots go through the same [recognise] path, one screenshot at a time,
 * so both show the same progress and can be cancelled the same way ([ImportSession]).
 */
interface ScreenshotSource {
    /**
     * Lets the user pick screenshots. [limit] is a hint for the picker; a picker that ignores it can
     * return more, and the caller checks the count.
     */
    suspend fun pickScreenshots(limit: Int): PickResult

    /** Recognises the text of [screenshot]. Cancellable: it stops when its coroutine is cancelled. */
    suspend fun recognise(screenshot: Screenshot): RecognitionResult

    /** Screenshots delivered from outside the app (the future share target), one list per import. */
    val delivered: Flow<List<Screenshot>>
}

/** The outcome of [ScreenshotSource.pickScreenshots]. */
sealed interface PickResult {
    /** The picked screenshots, in the order the user picked them. */
    data class Picked(val screenshots: List<Screenshot>) : PickResult

    /** The user closed the picker without choosing anything. */
    data object Cancelled : PickResult
}

/** The outcome of [ScreenshotSource.recognise]. */
sealed interface RecognitionResult {
    /** The recognised text of the screenshot. */
    data class Page(val page: OcrPage) : RecognitionResult

    /** The screenshot could not be recognised. */
    data class Failed(val reason: ScreenshotFailure) : RecognitionResult
}

/** Why a screenshot could not be used. An enum, so the UI can show its own message for each reason. */
enum class ScreenshotFailure {
    /** A picked file could not be read or decoded as an image. */
    IMAGE_UNREADABLE,

    /** Text recognition failed on a picked image. */
    RECOGNITION_FAILED,
}
