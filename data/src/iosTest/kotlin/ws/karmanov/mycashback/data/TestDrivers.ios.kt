package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.random.Random
import ws.karmanov.mycashback.data.db.CashbackDatabase

private var inMemoryCount = 0

private val runId: String = Random.nextLong().toULong().toString(16)

@OptIn(ExperimentalForeignApi::class)
private val testDirectory: String by lazy {
    val path = "${NSTemporaryDirectory()}cashback-test-$runId"
    NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
    path
}

/** An in-memory database with a name unique to this call, so tests never share one. */
actual fun inMemoryDriver(): SqlDriver =
    NativeSqliteDriver(
        schema = CashbackDatabase.Schema,
        name = "memory-$runId-${inMemoryCount++}.db",
        onConfiguration = { config ->
            config.copy(
                inMemory = true,
                extendedConfig = config.extendedConfig.copy(foreignKeyConstraints = true),
            )
        },
    )

actual fun fileDriver(name: String): SqlDriver =
    NativeSqliteDriver(
        schema = CashbackDatabase.Schema,
        name = name,
        onConfiguration = { config ->
            config.copy(
                extendedConfig = config.extendedConfig.copy(basePath = testDirectory, foreignKeyConstraints = true),
            )
        },
    )
