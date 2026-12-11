package ws.karmanov.mycashback.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ws.karmanov.mycashback.data.db.CashbackDatabase

/**
 * Local storage of banks and their monthly cashback rules.
 *
 * Construction does no I/O. The database is opened by the first operation (a suspend call or the
 * first collection of a flow), on [dispatcher], exactly once.
 *
 * Create it with the platform factory `createCashbackStore`.
 *
 * @param openDriver builds the platform driver. Called once, on [dispatcher].
 * @param dispatcher every database access runs on it; the platform factories pass `Dispatchers.IO`.
 */
class CashbackStore internal constructor(
    private val openDriver: () -> SqlDriver,
    private val dispatcher: CoroutineDispatcher,
) {
    private val openMutex = Mutex()
    private var opened: OpenDatabase? = null

    /** Opens the database on first use. Must run on [dispatcher]. */
    internal suspend fun ensureOpen(): OpenDatabase = openMutex.withLock {
        opened ?: open().also { opened = it }
    }

    private fun open(): OpenDatabase {
        val driver = openDriver()
        val schema = CashbackDatabase.Schema
        // The Android and iOS drivers create or migrate the schema themselves and leave
        // user_version at the schema version; a bare driver (JDBC in the host tests) does not.
        val version = driver.userVersion()
        if (version == 0L) {
            schema.create(driver)
            driver.execute(null, "PRAGMA user_version = ${schema.version}", 0)
        } else if (version < schema.version) {
            schema.migrate(driver, version, schema.version)
            driver.execute(null, "PRAGMA user_version = ${schema.version}", 0)
        }
        return OpenDatabase(driver, CashbackDatabase(driver))
    }

    /** Runs [block] against the open database on the store dispatcher, opening it first if needed. */
    internal suspend fun <T> withDatabase(block: suspend OpenDatabase.() -> T): T =
        withContext(dispatcher) { ensureOpen().block() }

    /**
     * A flow of the query's rows that re-emits whenever a table the query reads changes. The
     * database is opened, and the rows are read, on the store dispatcher.
     */
    internal fun <T : Any> queryFlow(query: OpenDatabase.() -> Query<T>): Flow<List<T>> =
        flow { emitAll(ensureOpen().query().asFlow().mapToList(dispatcher)) }.flowOn(dispatcher)

    /** The recency counter, which every successful import and manual rule increments. For tests. */
    internal suspend fun recencyCounterValue(): Long =
        withDatabase { db.recencyCounterQueries.recencyCounterValue().executeAsOne() }
}

/** The driver and the generated database, once opened. */
internal class OpenDatabase(
    val driver: SqlDriver,
    val db: CashbackDatabase,
)

/** `PRAGMA user_version`: the schema version stored in the database file, 0 for a new database. */
internal fun SqlDriver.userVersion(): Long = pragmaLong("user_version")

/** Reads an integer `PRAGMA`. */
internal fun SqlDriver.pragmaLong(name: String): Long =
    executeQuery(
        identifier = null,
        sql = "PRAGMA $name",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L) },
        parameters = 0,
    ).value
