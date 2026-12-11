package ws.karmanov.mycashback.ui

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** Entry point for the iOS app: hosts [App] in a UIKit view controller. */
fun MainViewController(): UIViewController = ComposeUIViewController { App() }
