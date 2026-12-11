package ws.karmanov.mycashback.ui.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.ui.importing.ImportSession
import ws.karmanov.mycashback.ui.importing.PendingImports
import ws.karmanov.mycashback.ui.importing.ScreenshotSource

/**
 * The objects the whole app shares. Android creates one per process, so it survives Activity
 * recreation; iOS creates one per view controller.
 *
 * @param screenshotSource where imports come from; null hides the import entry point, and "add"
 *   opens the manual editor directly.
 * @param scope runs the session's and the import's background work for the life of the container.
 */
class AppContainer(
    val store: CashbackStore,
    val clock: AppClock,
    val screenshotSource: ScreenshotSource?,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    val session: AppSession = AppSession(store, clock, scope)

    val pendingImports: PendingImports = PendingImports()

    /**
     * The screenshot import, for the life of the container, so a running import survives Android
     * Activity recreation; null when there is no [screenshotSource].
     */
    val importSession: ImportSession? = screenshotSource?.let { ImportSession(it, pendingImports, scope) }

    private val _requestedOverviewMonth = MutableStateFlow<YearMonth?>(null)

    /** A month the overview should show next (after an import is saved), until the overview consumes it. */
    val requestedOverviewMonth: StateFlow<YearMonth?> = _requestedOverviewMonth.asStateFlow()

    /** Asks the overview to show [month]. */
    fun requestOverviewMonth(month: YearMonth) {
        _requestedOverviewMonth.value = month
    }

    /** Clears the request for [month], once the overview has acted on it. A newer request is kept. */
    fun consumeOverviewMonthRequest(month: YearMonth) {
        _requestedOverviewMonth.compareAndSet(month, null)
    }
}
