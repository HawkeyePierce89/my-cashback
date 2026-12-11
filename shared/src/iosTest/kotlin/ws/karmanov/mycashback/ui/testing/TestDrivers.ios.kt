package ws.karmanov.mycashback.ui.testing

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import kotlin.random.Random
import ws.karmanov.mycashback.data.db.CashbackDatabase

private var inMemoryCount = 0

private val runId: String = Random.nextLong().toULong().toString(16)

/** An in-memory database with a name unique to this call, so tests never share one. */
actual fun inMemoryDriver(): SqlDriver =
    NativeSqliteDriver(
        schema = CashbackDatabase.Schema,
        name = "shared-memory-$runId-${inMemoryCount++}.db",
        onConfiguration = { config ->
            config.copy(
                inMemory = true,
                extendedConfig = config.extendedConfig.copy(foreignKeyConstraints = true),
            )
        },
    )
