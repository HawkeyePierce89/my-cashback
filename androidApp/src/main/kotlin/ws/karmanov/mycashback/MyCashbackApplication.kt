package ws.karmanov.mycashback

import android.app.Application
import ws.karmanov.mycashback.data.createCashbackStore
import ws.karmanov.mycashback.ui.app.AppContainer
import ws.karmanov.mycashback.ui.app.SystemAppClock

/**
 * Holds the one [AppContainer] of the process, so every Activity instance shares one store, one
 * session and the pending imports, and a recreated Activity keeps them.
 */
class MyCashbackApplication : Application() {
    // Only captures the application context; the database is opened by the first read, on the
    // store dispatcher. No database I/O happens at startup. No screenshot source yet, so the import
    // entry point stays hidden.
    val container: AppContainer by lazy {
        AppContainer(createCashbackStore(this), SystemAppClock, screenshotSource = null)
    }
}
