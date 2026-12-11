package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import ws.karmanov.mycashback.data.db.CashbackDatabase

/** The database file name inside the store directory. */
internal const val DATABASE_NAME: String = "cashback.db"

/** The store directory under `Library/Application Support` when none is given. */
internal const val DEFAULT_DIRECTORY_NAME: String = "MyCashback"

/**
 * Creates the store backed by `cashback.db` in [directory].
 *
 * Does no file-system work. The database is opened by the store's first operation, on
 * `Dispatchers.IO`; that is when a null [directory] is resolved to
 * `Library/Application Support/MyCashback` and the directory is created if missing.
 *
 * @param directory the directory holding the database, for example an App Group container path.
 */
fun createCashbackStore(directory: String? = null): CashbackStore =
    CashbackStore(openDriver = { openIosDriver(directory) }, dispatcher = Dispatchers.IO)

private fun openIosDriver(directory: String?): SqlDriver {
    val resolved = directory ?: defaultDirectory()
    createDirectory(resolved)
    return NativeSqliteDriver(
        schema = CashbackDatabase.Schema,
        name = DATABASE_NAME,
        onConfiguration = { config ->
            config.copy(
                extendedConfig = config.extendedConfig.copy(
                    basePath = resolved,
                    foreignKeyConstraints = true,
                ),
            )
        },
    )
}

private fun defaultDirectory(): String {
    val supportDirectory = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String
        ?: error("Application Support directory is unavailable")
    return "$supportDirectory/$DEFAULT_DIRECTORY_NAME"
}

@OptIn(ExperimentalForeignApi::class)
private fun createDirectory(path: String) {
    val created = NSFileManager.defaultManager.createDirectoryAtPath(
        path = path,
        withIntermediateDirectories = true,
        attributes = null,
        error = null,
    )
    check(created) { "Cannot create the store directory $path" }
}
