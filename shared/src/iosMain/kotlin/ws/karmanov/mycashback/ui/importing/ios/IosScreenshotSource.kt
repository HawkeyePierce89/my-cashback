package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.coroutines.flow.Flow
import ws.karmanov.mycashback.ui.importing.PickResult
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.Screenshot
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import ws.karmanov.mycashback.ui.importing.ScreenshotInbox
import ws.karmanov.mycashback.ui.importing.ScreenshotSource

/**
 * The iOS [ScreenshotSource]: [picker] picks, each screenshot's bytes are loaded from its item
 * provider into memory and recognised by [recognizer], and [inbox] holds delivered screenshots.
 * Nothing is written to the app's storage.
 */
class IosScreenshotSource internal constructor(
    private val picker: PhotoPicker,
    private val recognizer: VisionRecognizer,
    private val inbox: ScreenshotInbox,
) : ScreenshotSource {

    /** The app's source: Vision with the app's settings, and an inbox nothing offers to yet. */
    constructor(picker: PhotoPicker) : this(picker, VisionRecognizer(), ScreenshotInbox())

    override suspend fun pickScreenshots(limit: Int): PickResult = picker.pick(limit)

    /** A screenshot from another source, or a provider without image data, is unreadable. */
    override suspend fun recognise(screenshot: Screenshot): RecognitionResult {
        val provider = (screenshot as? ItemProviderScreenshot)?.provider
            ?: return RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        val data = loadImageData(provider) ?: return RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        return recognizer.recognise(data)
    }

    override val delivered: Flow<List<Screenshot>> = inbox.delivered
}
