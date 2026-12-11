package ws.karmanov.mycashback

import android.app.Application
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.createCashbackStore

/** Holds the one [CashbackStore] of the process, so every Activity instance shares one database driver. */
class MyCashbackApplication : Application() {
    // Only captures the application context; the database is opened by the first read, on the
    // store dispatcher. No database I/O happens at startup.
    val store: CashbackStore by lazy { createCashbackStore(this) }
}
