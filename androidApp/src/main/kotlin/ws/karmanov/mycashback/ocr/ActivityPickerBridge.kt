package ws.karmanov.mycashback.ocr

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ws.karmanov.mycashback.ui.importing.MAX_SCREENSHOTS
import ws.karmanov.mycashback.ui.importing.PickResult

/** Lets the user pick screenshots; an empty selection is [PickResult.Cancelled]. */
interface ScreenshotPicker {
    /** Opens the picker for at most [limit] screenshots (a hint: a fallback picker may ignore it). */
    suspend fun pick(limit: Int): PickResult
}

/**
 * The system photo picker, for the life of the process. The current Activity registers the picker
 * contract in `onCreate` ([register]) and its launcher is attached until the Activity is destroyed.
 *
 * A [pick] waits on a process-level deferred, not on the Activity: when the Activity is recreated
 * while the picker is open (a rotation, a theme change), the new Activity registers the contract
 * under the same key, the result registry hands it the result, and it completes the same pick.
 *
 * When the process was killed while the picker was open, the restored Activity gets the result but no
 * pick waits for it any more: the bridge hands such a result to [onUnclaimed] (the app's screenshot
 * inbox), so the picked screenshots are still imported.
 *
 * The contract is [PickMultipleVisualMedia] with [MAX_SCREENSHOTS]: the Android photo picker (API 33
 * and later, or the Google Play services backport on API 26–29, see the manifest) enforces it. The
 * `ACTION_OPEN_DOCUMENT` fallback ignores it; the import session checks the count anyway.
 *
 * Used from the main thread only.
 */
class ActivityPickerBridge(
    private val onUnclaimed: (List<UriScreenshot>) -> Unit = {},
) : ScreenshotPicker {
    private var launcher: ActivityResultLauncher<PickVisualMediaRequest>? = null
    private var pending: CompletableDeferred<List<Uri>>? = null

    /** Whether this process launched a picker whose result has not come back yet. */
    private var launched = false

    /** The picker contract the Activity registers. */
    val contract: PickMultipleVisualMedia get() = PickMultipleVisualMedia(MAX_SCREENSHOTS)

    /** Whether an Activity's launcher is attached (for tests). */
    val isAttached: Boolean @MainThread get() = launcher != null

    /** Whether a pick waits for its result (for tests). */
    val isPicking: Boolean @MainThread get() = pending != null

    /**
     * Registers the picker contract in [activity] (call it in `onCreate`, before the Activity is
     * started) and attaches its launcher until the Activity is destroyed.
     */
    @MainThread
    fun register(activity: ComponentActivity) {
        val registered = activity.registerForActivityResult(contract, ::deliver)
        attach(registered)
        activity.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) = detach(registered)
            },
        )
    }

    /** Makes [launcher] the one [pick] launches. */
    @MainThread
    fun attach(launcher: ActivityResultLauncher<PickVisualMediaRequest>) {
        this.launcher = launcher
    }

    /** Forgets [launcher], unless another one was attached since (the recreated Activity's). */
    @MainThread
    fun detach(launcher: ActivityResultLauncher<PickVisualMediaRequest>) {
        if (this.launcher === launcher) this.launcher = null
    }

    /**
     * The picker's result: completes the waiting [pick]. The late result of a pick its caller gave up
     * is dropped. A result this process never launched a picker for (it was restarted while the
     * picker was open) goes to [onUnclaimed], unless it is empty.
     */
    @MainThread
    fun deliver(uris: List<Uri>) {
        val waiting = pending
        val wasLaunched = launched
        pending = null
        launched = false
        when {
            waiting != null -> waiting.complete(uris)
            !wasLaunched && uris.isNotEmpty() -> onUnclaimed(uris.map(::UriScreenshot))
        }
    }

    /**
     * Opens the picker and waits for its result: [PickResult.Picked] with one [UriScreenshot] per
     * picked image, in order, or [PickResult.Cancelled] for an empty result. With no Activity
     * attached there is nothing to show the picker on, which is [PickResult.Cancelled] too.
     * Cancelling the caller forgets the pick; its late result is dropped.
     */
    override suspend fun pick(limit: Int): PickResult = withContext(Dispatchers.Main.immediate) {
        val launcher = launcher ?: return@withContext PickResult.Cancelled
        // A previous pick still waiting (its picker never answered) is given up as cancelled.
        pending?.complete(emptyList())
        val result = CompletableDeferred<List<Uri>>()
        pending = result
        try {
            launcher.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
            launched = true
            val uris = result.await()
            if (uris.isEmpty()) PickResult.Cancelled else PickResult.Picked(uris.map(::UriScreenshot))
        } finally {
            if (pending === result) pending = null
        }
    }
}
