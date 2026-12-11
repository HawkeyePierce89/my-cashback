package ws.karmanov.mycashback.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.app.AppNavigation
import ws.karmanov.mycashback.ui.app.AppTheme
import ws.karmanov.mycashback.ui.app.LocalSnackbarHostState

/**
 * The app's root: the theme, the app snackbar and the navigation host.
 *
 * Every start of the host (app launch and each return to the foreground, on both platforms) runs
 * [ws.karmanov.mycashback.ui.app.AppSession.onForeground], which refreshes the date and deletes the
 * past months. It is idempotent, so the extra start after an Android rotation does nothing. While the
 * host stays started, [ws.karmanov.mycashback.ui.app.AppSession.watchDayChange] repeats it every
 * minute, so the date crossing midnight and the month changing are noticed without leaving the app.
 */
@Composable
fun App(container: AppContainer) {
    LifecycleStartEffect(container.session) {
        container.session.onForeground()
        onStopOrDispose { }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(container.session, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { container.session.watchDayChange() }
    }
    AppTheme {
        val snackbar = remember { SnackbarHostState() }
        CompositionLocalProvider(LocalSnackbarHostState provides snackbar) {
            AppNavigation(container)
        }
    }
}
