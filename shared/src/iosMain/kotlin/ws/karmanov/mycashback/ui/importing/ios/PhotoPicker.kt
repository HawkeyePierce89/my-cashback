package ws.karmanov.mycashback.ui.importing.ios

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSItemProvider
import platform.PhotosUI.PHPickerConfiguration
import platform.PhotosUI.PHPickerFilter
import platform.PhotosUI.PHPickerResult
import platform.PhotosUI.PHPickerViewController
import platform.PhotosUI.PHPickerViewControllerDelegateProtocol
import platform.UIKit.UIAdaptivePresentationControllerDelegateProtocol
import platform.UIKit.UIPresentationController
import platform.UIKit.presentationController
import platform.UIKit.UIViewController
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import ws.karmanov.mycashback.ui.importing.PickResult
import kotlin.coroutines.resume
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference

/** A screenshot on iOS: the item provider the photo picker returned. Nothing is copied to a file. */
class ItemProviderScreenshot(val provider: NSItemProvider) : ws.karmanov.mycashback.ui.importing.Screenshot

/**
 * The system photo picker, `PHPickerViewController`. It runs out of process and needs no photo
 * library access, so the app asks for no permission and declares no usage description.
 *
 * It presents from the controller given to [attach], held weakly: the controller owns the app, which
 * owns this picker.
 */
@OptIn(ExperimentalNativeApi::class)
class PhotoPicker {
    private var host: WeakReference<UIViewController>? = null

    /** The delegate of the picker on screen, kept here because the picker holds its delegate weakly. */
    private var active: PickerDelegate? = null

    /** Makes [controller] the one the picker is presented from. */
    fun attach(controller: UIViewController) {
        host = WeakReference(controller)
    }

    /**
     * Shows the picker for at most [limit] images. Choosing nothing, closing the picker, or having no
     * attached controller gives [PickResult.Cancelled]; cancelling the caller closes the picker.
     */
    suspend fun pick(limit: Int): PickResult = withContext(Dispatchers.Main) {
        val host = host?.get() ?: return@withContext PickResult.Cancelled
        var presenter: UIViewController = host
        while (true) presenter = presenter.presentedViewController ?: break
        suspendCancellableCoroutine<PickResult> { continuation ->
            val configuration = PHPickerConfiguration().apply {
                selectionLimit = limit.toLong()
                filter = PHPickerFilter.imagesFilter
            }
            val picker = PHPickerViewController(configuration = configuration)
            lateinit var delegate: PickerDelegate
            // Only this pick's own delegate is forgotten, never the one of a picker opened since.
            val forget = { if (active === delegate) active = null }
            delegate = PickerDelegate { result ->
                forget()
                if (continuation.isActive) continuation.resume(result)
            }
            active = delegate
            picker.delegate = delegate
            picker.presentationController?.delegate = delegate
            continuation.invokeOnCancellation {
                dispatch_async(dispatch_get_main_queue()) {
                    forget()
                    picker.dismissViewControllerAnimated(true, completion = null)
                }
            }
            presenter.presentViewController(picker, animated = true, completion = null)
        }
    }

    private class PickerDelegate(
        private val onResult: (PickResult) -> Unit,
    ) : NSObject(), PHPickerViewControllerDelegateProtocol, UIAdaptivePresentationControllerDelegateProtocol {

        override fun picker(picker: PHPickerViewController, didFinishPicking: List<*>) {
            picker.dismissViewControllerAnimated(true, completion = null)
            val screenshots = didFinishPicking.mapNotNull { (it as? PHPickerResult)?.itemProvider?.let(::ItemProviderScreenshot) }
            onResult(if (screenshots.isEmpty()) PickResult.Cancelled else PickResult.Picked(screenshots))
        }

        /** The picker was swiped away. */
        override fun presentationControllerDidDismiss(presentationController: UIPresentationController) {
            onResult(PickResult.Cancelled)
        }
    }
}

/** The uniform type every picked image conforms to. */
private const val IMAGE_TYPE = "public.image"

/**
 * Loads the image bytes of [provider] into memory with `loadDataRepresentation`; no file is copied.
 * Null when the provider holds no image or the load fails. Cancelling the caller cancels the load.
 */
internal suspend fun loadImageData(provider: NSItemProvider): NSData? {
    if (!provider.hasItemConformingToTypeIdentifier(IMAGE_TYPE)) return null
    return suspendCancellableCoroutine { continuation ->
        val progress = provider.loadDataRepresentationForTypeIdentifier(IMAGE_TYPE) { data, _ ->
            if (continuation.isActive) continuation.resume(data)
        }
        continuation.invokeOnCancellation { progress.cancel() }
    }
}
