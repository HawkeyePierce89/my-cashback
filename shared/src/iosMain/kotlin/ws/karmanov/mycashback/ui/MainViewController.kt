package ws.karmanov.mycashback.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.app.SystemAppClock

/**
 * Entry point for the iOS app: hosts [App] in a UIKit view controller, with the container from
 * [createIosAppContainer]. The iOS edge-swipe back gesture is handled by Compose and reaches the
 * navigation host and the screens' back handlers.
 */
fun MainViewController(): UIViewController {
    val container = createIosAppContainer()
    return ComposeUIViewController { App(container) }
}

/**
 * The iOS app container: the real store in [directory] (the app's default location when null), the
 * system clock, and no screenshot source yet, so the import entry point stays hidden.
 *
 * It does no file-system work: the database is opened by the first read, on the store dispatcher.
 */
fun createIosAppContainer(directory: String? = null): AppContainer =
    AppContainer(createCashbackStore(directory), SystemAppClock, screenshotSource = null)
