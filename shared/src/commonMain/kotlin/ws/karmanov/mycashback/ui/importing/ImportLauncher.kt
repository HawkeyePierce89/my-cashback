package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.ui.common.UiMessage

/** Where an import attempt leads. */
sealed interface ImportOutcome {
    /** Entries were recognised and kept in [PendingImports] under [importId]: open the confirmation. */
    data class Confirm(val importId: Long) : ImportOutcome

    /** The screenshots were read, but no cashback category was recognised on them. */
    data object NothingRecognised : ImportOutcome

    /** The user closed the picker; nothing happens. */
    data object Cancelled : ImportOutcome

    /** The import failed; show [message]. */
    data class Failed(val message: UiMessage) : ImportOutcome
}

/**
 * The plain-Kotlin logic of starting an import: pick screenshots, recognise the cashback entries on
 * their pages through [CashbackImport.entries], and keep them in [pendingImports] for the
 * confirmation screen. Pages delivered from outside the app follow the same path.
 *
 * Nothing here throws: an unexpected failure of the source or the parser becomes
 * [ImportOutcome.Failed] with [UiMessage.ScreenshotFailed].
 */
class ImportLauncher(
    private val source: ScreenshotSource,
    private val pendingImports: PendingImports,
) {
    /** Lets the user pick screenshots and returns where the import leads. */
    suspend fun pick(): ImportOutcome {
        val result = try {
            source.pickScreenshots()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return recognitionFailed()
        }
        return when (result) {
            is ScreenshotResult.Pages -> fromPages(result.pages)
            ScreenshotResult.Cancelled -> ImportOutcome.Cancelled
            is ScreenshotResult.Failed -> ImportOutcome.Failed(UiMessage.ScreenshotFailed(result.reason))
        }
    }

    /**
     * The outcome of each import delivered from outside the app ([ScreenshotSource.deliveredPages]),
     * in delivery order. A failure of the source ends the flow with one [ImportOutcome.Failed].
     */
    val delivered: Flow<ImportOutcome> =
        source.deliveredPages
            .map(::fromPages)
            .catch { e ->
                if (e is CancellationException) throw e
                emit(recognitionFailed())
            }

    /** Recognises the entries on [pages] and keeps them for the confirmation, unless there are none. */
    fun fromPages(pages: List<OcrPage>): ImportOutcome {
        val entries = try {
            CashbackImport.entries(pages)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return recognitionFailed()
        }
        if (entries.isEmpty()) return ImportOutcome.NothingRecognised
        return ImportOutcome.Confirm(pendingImports.put(entries))
    }

    private fun recognitionFailed(): ImportOutcome =
        ImportOutcome.Failed(UiMessage.ScreenshotFailed(ScreenshotFailure.RECOGNITION_FAILED))
}
