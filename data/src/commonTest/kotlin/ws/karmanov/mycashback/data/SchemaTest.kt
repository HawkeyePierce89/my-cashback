package ws.karmanov.mycashback.data

import app.cash.sqldelight.db.QueryResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SchemaTest {
    @Test
    fun schemaOpensAtVersionOneOnInMemoryDriver() = runTest {
        val store = testStore()
        assertEquals(1L, store.withDatabase { driver.userVersion() })
    }

    @Test
    fun allThreeTablesArePresent() = runTest {
        val store = testStore()
        val tables = store.withDatabase {
            driver.executeQuery(
                identifier = null,
                sql = "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'",
                mapper = { cursor ->
                    val names = mutableSetOf<String>()
                    while (cursor.next().value) names += cursor.getString(0)!!
                    QueryResult.Value(names)
                },
                parameters = 0,
            ).value
        }
        assertEquals(setOf("bank", "cashback_rule", "recency_counter"), tables)
    }

    @Test
    fun recencyCounterStartsAtZero() = runTest {
        assertEquals(0L, testStore().recencyCounterValue())
    }

    @Test
    fun foreignKeysAreEnforcedByTheTestDrivers() = runTest {
        assertEquals(1L, testStore().withDatabase { driver.pragmaLong("foreign_keys") })
    }

    @Test
    fun fileDatabaseReopensWithoutRecreatingTheSchema() = runTest {
        val name = "schema-reopen.db"
        val first = testStore { fileDriver(name) }
        first.withDatabase { db.recencyCounterQueries.incrementCounter() }
        assertEquals(1L, first.recencyCounterValue())

        val second = testStore { fileDriver(name) }
        assertEquals(1L, second.withDatabase { driver.userVersion() })
        assertEquals(1L, second.recencyCounterValue())
    }
}
