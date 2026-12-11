package ws.karmanov.mycashback.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController
import ws.karmanov.mycashback.data.createCashbackStore

/**
 * Entry point for the iOS app: hosts [App] in a UIKit view controller.
 *
 * [createCashbackStore] does no file-system work; the database is opened by the screen's first
 * read, on the store dispatcher.
 */
fun MainViewController(): UIViewController {
    val store = createCashbackStore()
    return ComposeUIViewController { App(store) }
}
