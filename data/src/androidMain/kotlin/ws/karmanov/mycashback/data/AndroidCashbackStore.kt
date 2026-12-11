package ws.karmanov.mycashback.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import ws.karmanov.mycashback.data.db.CashbackDatabase

/** The database file, in the app's private database directory. */
internal const val DATABASE_NAME: String = "cashback.db"

/**
 * Creates the store backed by `cashback.db` in the app's private database directory.
 *
 * Does no I/O: it only keeps the application context. The database is opened by the store's first
 * operation, on `Dispatchers.IO`.
 */
fun createCashbackStore(context: Context): CashbackStore {
    val appContext = context.applicationContext
    return CashbackStore(openDriver = { openAndroidDriver(appContext) }, dispatcher = Dispatchers.IO)
}

private fun openAndroidDriver(context: Context): SqlDriver =
    AndroidSqliteDriver(
        schema = CashbackDatabase.Schema,
        context = context,
        name = DATABASE_NAME,
        callback = object : AndroidSqliteDriver.Callback(CashbackDatabase.Schema) {
            override fun onConfigure(db: SupportSQLiteDatabase) {
                super.onConfigure(db)
                db.setForeignKeyConstraintsEnabled(true)
            }
        },
    )
