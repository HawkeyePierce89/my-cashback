package ws.karmanov.mycashback.ocr

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.flow.Flow
import ws.karmanov.mycashback.ui.importing.PickResult
import ws.karmanov.mycashback.ui.importing.RecognitionResult
import ws.karmanov.mycashback.ui.importing.Screenshot
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import ws.karmanov.mycashback.ui.importing.ScreenshotInbox
import ws.karmanov.mycashback.ui.importing.ScreenshotSource
import java.io.FileNotFoundException

/** A screenshot on Android: the content [uri] the picker (or a share) granted. Nothing is copied. */
data class UriScreenshot(val uri: Uri) : Screenshot

/**
 * The Android [ScreenshotSource]: [picker] picks, [engine] recognises each screenshot straight from
 * its content stream through [contentResolver], and [inbox] holds delivered screenshots. Nothing is
 * persisted: no file is written to the app's storage.
 */
class AndroidScreenshotSource(
    private val picker: ScreenshotPicker,
    private val engine: PaddleOcrEngine,
    private val contentResolver: ContentResolver,
    private val inbox: ScreenshotInbox,
) : ScreenshotSource {
    override suspend fun pickScreenshots(limit: Int): PickResult = picker.pick(limit)

    /** A screenshot from another source, or a URI that cannot be opened, is unreadable. */
    override suspend fun recognise(screenshot: Screenshot): RecognitionResult {
        val uri = (screenshot as? UriScreenshot)?.uri
            ?: return RecognitionResult.Failed(ScreenshotFailure.IMAGE_UNREADABLE)
        return engine.recognise {
            contentResolver.openInputStream(uri) ?: throw FileNotFoundException("no stream for $uri")
        }
    }

    override val delivered: Flow<List<Screenshot>> = inbox.delivered
}
