package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.core.parser.OcrPage
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.overview.AddPrefill

/** The most screenshots one import takes. A larger selection is rejected as a whole. */
const val MAX_SCREENSHOTS: Int = 10

/** Where a finished import leads. */
sealed interface ImportOutcome {
    /** Entries were recognised and kept in [PendingImports] under [importId]: open the confirmation. */
    data class Confirm(val importId: Long) : ImportOutcome

    /** The screenshots were read, but no cashback category was recognised on them. */
    data object NothingRecognised : ImportOutcome

    /** The import failed; show [message]. */
    data class Failed(val message: UiMessage) : ImportOutcome
}

/** What the [ImportSession] is doing. */
sealed interface ImportState {
    /** Nothing: an import can start. */
    data object Idle : ImportState

    /** The system picker is open. */
    data object Picking : ImportState

    /** The user picked [selected] screenshots, more than [limit]; nothing was recognised. */
    data class TooMany(val selected: Int, val limit: Int) : ImportState

    /** Screenshot [index] (zero-based) of [total] is being recognised. */
    data class Recognising(val index: Int, val total: Int) : ImportState

    /**
     * The import ended with [outcome], for an add flow that started with [prefill]. It stays here
     * until the navigation has acted on it and calls [ImportSession.consume].
     */
    data class Finished(val outcome: ImportOutcome, val prefill: AddPrefill) : ImportState
}

/**
 * The screenshot import, from the picker to the recognised entries: pick screenshots, recognise them
 * one by one with progress, read the cashback entries on their pages through [CashbackImport.entries]
 * and keep them in [pendingImports] for the confirmation screen. Screenshots delivered from outside
 * the app ([ScreenshotSource.delivered]) follow the same path; a delivery that arrives while another
 * import runs waits until that import is over.
 *
 * It lives in the app container for the life of the process, so an import keeps running across an
 * Android Activity recreation. Used from the main thread only.
 *
 * Nothing here throws: an unexpected failure of the source or the parser finishes the import with
 * [UiMessage.ScreenshotFailed] for [ScreenshotFailure.RECOGNITION_FAILED].
 */
class ImportSession(
    private val source: ScreenshotSource,
    private val pendingImports: PendingImports,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)

    /** What the session is doing. */
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /** Deliveries waiting for the session to be idle, oldest first. */
    private val waiting = ArrayDeque<Delivery>()

    /** The prefill of the running import. */
    private var prefill = AddPrefill()

    /** The picker or the recognition of the running import. */
    private var job: Job? = null

    init {
        scope.launch {
            try {
                source.delivered.collect { screenshots ->
                    // An empty delivery has nothing to import.
                    if (screenshots.isNotEmpty()) enqueue(Delivery.Screenshots(screenshots))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                enqueue(Delivery.SourceFailed)
            }
        }
    }

    /** Opens the picker for an add flow that started with [prefill]. Does nothing unless [ImportState.Idle]. */
    fun pick(prefill: AddPrefill) {
        if (_state.value != ImportState.Idle) return
        this.prefill = prefill
        openPicker()
    }

    /** After [ImportState.TooMany]: opens the picker again for the same add flow. */
    fun pickAgain() {
        if (_state.value !is ImportState.TooMany) return
        openPicker()
    }

    /**
     * Abandons the running import: closes the too-many question or stops the recognition. Goes back
     * to [ImportState.Idle] with no outcome and no pending import. Does nothing when idle or finished.
     */
    fun cancel() {
        when (_state.value) {
            ImportState.Picking, is ImportState.TooMany, is ImportState.Recognising -> {
                job?.cancel()
                job = null
                becomeIdle()
            }
            ImportState.Idle, is ImportState.Finished -> Unit
        }
    }

    /** The navigation has acted on [ImportState.Finished]: goes back to idle. Does nothing otherwise. */
    fun consume() {
        if (_state.value !is ImportState.Finished) return
        becomeIdle()
    }

    private fun openPicker() {
        _state.value = ImportState.Picking
        job = scope.launch {
            val result = try {
                source.pickScreenshots(MAX_SCREENSHOTS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finish(recognitionFailed())
                return@launch
            }
            when (result) {
                PickResult.Cancelled -> becomeIdle()
                is PickResult.Picked -> start(result.screenshots)
            }
        }
    }

    /** Checks the count of [screenshots] and recognises them. Runs in the import's [job]. */
    private suspend fun start(screenshots: List<Screenshot>) {
        when {
            screenshots.isEmpty() -> becomeIdle()
            screenshots.size > MAX_SCREENSHOTS -> _state.value = ImportState.TooMany(screenshots.size, MAX_SCREENSHOTS)
            else -> finish(recognise(screenshots))
        }
    }

    private suspend fun recognise(screenshots: List<Screenshot>): ImportOutcome {
        val pages = ArrayList<OcrPage>(screenshots.size)
        for ((index, screenshot) in screenshots.withIndex()) {
            _state.value = ImportState.Recognising(index, screenshots.size)
            val result = try {
                source.recognise(screenshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return recognitionFailed()
            }
            when (result) {
                is RecognitionResult.Page -> pages += result.page
                is RecognitionResult.Failed -> return ImportOutcome.Failed(UiMessage.ScreenshotFailed(result.reason))
            }
        }
        val entries = try {
            CashbackImport.entries(pages)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return recognitionFailed()
        }
        // A cancelled import keeps nothing.
        currentCoroutineContext().ensureActive()
        if (entries.isEmpty()) return ImportOutcome.NothingRecognised
        return ImportOutcome.Confirm(pendingImports.put(entries))
    }

    private suspend fun finish(outcome: ImportOutcome) {
        currentCoroutineContext().ensureActive()
        job = null
        _state.value = ImportState.Finished(outcome, prefill)
    }

    private fun enqueue(delivery: Delivery) {
        waiting.addLast(delivery)
        startWaiting()
    }

    private fun becomeIdle() {
        _state.value = ImportState.Idle
        startWaiting()
    }

    /** Starts the oldest waiting delivery when the session is idle. A delivery has no prefill. */
    private fun startWaiting() {
        if (_state.value != ImportState.Idle) return
        val delivery = waiting.removeFirstOrNull() ?: return
        prefill = AddPrefill()
        when (delivery) {
            Delivery.SourceFailed -> _state.value = ImportState.Finished(recognitionFailed(), prefill)
            is Delivery.Screenshots -> {
                val screenshots = delivery.screenshots
                if (screenshots.size > MAX_SCREENSHOTS) {
                    _state.value = ImportState.TooMany(screenshots.size, MAX_SCREENSHOTS)
                    return
                }
                // The state leaves Idle at once, so a pick in between does nothing.
                _state.value = ImportState.Recognising(0, screenshots.size)
                job = scope.launch { finish(recognise(screenshots)) }
            }
        }
    }

    private fun recognitionFailed(): ImportOutcome =
        ImportOutcome.Failed(UiMessage.ScreenshotFailed(ScreenshotFailure.RECOGNITION_FAILED))

    /** Something delivered from outside the app, waiting to be imported. */
    private sealed interface Delivery {
        data class Screenshots(val screenshots: List<Screenshot>) : Delivery

        /** The delivery stream failed; the user is told once. */
        data object SourceFailed : Delivery
    }
}
