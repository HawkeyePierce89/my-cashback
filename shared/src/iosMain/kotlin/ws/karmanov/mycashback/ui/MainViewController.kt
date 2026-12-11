package ws.karmanov.mycashback.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.app.SystemAppClock
import ws.karmanov.mycashback.ui.importing.ios.IosScreenshotSource
import ws.karmanov.mycashback.ui.importing.ios.PhotoPicker

/**
 * Entry point for the iOS app: hosts [App] in a UIKit view controller, with the container from
 * [createIosAppContainer]. The iOS edge-swipe back gesture is handled by Compose and reaches the
 * navigation host and the screens' back handlers. The photo picker is presented from this controller.
 */
fun MainViewController(): UIViewController {
    val picker = PhotoPicker()
    val container = createIosAppContainer(picker = picker)
    return ComposeUIViewController { App(container) }.also(picker::attach)
}

/**
 * The iOS app container: the real store in [directory] (the app's default location when null), the
 * system clock, and the screenshot import through [picker] and Apple Vision.
 *
 * It does no file-system work: the database is opened by the first read, on the store dispatcher.
 */
fun createIosAppContainer(directory: String? = null, picker: PhotoPicker = PhotoPicker()): AppContainer =
    AppContainer(createCashbackStore(directory), SystemAppClock, screenshotSource = IosScreenshotSource(picker))
