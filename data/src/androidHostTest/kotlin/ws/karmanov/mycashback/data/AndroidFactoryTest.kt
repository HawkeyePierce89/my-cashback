package ws.karmanov.mycashback.data

import android.app.Application
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs the real Android factory and AndroidSqliteDriver on the host, including the callback that
 * turns on foreign keys. The common tests cover the store itself on JDBC.
 */
@RunWith(RobolectricTestRunner::class)
class AndroidFactoryTest {
    private lateinit var context: Application

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun factoryCreatesNoDatabaseFile() {
        createCashbackStore(context)
        assertFalse(context.getDatabasePath(DATABASE_NAME).exists())
    }

    @Test
    fun firstOperationCreatesTheDatabaseAtSchemaVersionOne() = runTest {
        val store = createCashbackStore(context)
        assertEquals(0L, store.recencyCounterValue())
        assertTrue(context.getDatabasePath(DATABASE_NAME).exists())
        assertEquals(1L, store.withDatabase { driver.userVersion() })
    }

    @Test
    fun foreignKeysAreOnForTheStoreConnection() = runTest {
        val store = createCashbackStore(context)
        assertEquals(1L, store.withDatabase { driver.pragmaLong("foreign_keys") })
    }

    @Test
    fun ruleForMissingBankIsRejected() = runTest {
        val store = createCashbackStore(context)
        store.withDatabase {
            assertFails {
                db.cashbackRuleQueries.insert(
                    bankId = 999,
                    month = 202612,
                    categoryIdentity = "id:taxi",
                    categoryId = "taxi",
                    displayName = "Такси",
                    recognizedName = null,
                    percent = "5",
                    upTo = false,
                    baseRate = false,
                    source = RuleSource.MANUAL.dbValue,
                )
            }
        }
        assertEquals(0L, store.withDatabase { db.cashbackRuleQueries.countForBankMonth(999, 202612).executeAsOne() })
    }
}
