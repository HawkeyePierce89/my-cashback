package ws.karmanov.mycashback.ui

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import ws.karmanov.mycashback.data.createCashbackStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Runs the app's startup read through the real iOS factory, as linked into `:shared`.
 *
 * It proves that `:shared`'s iOS binaries link against SQLite and that the factory defers all
 * file-system work to the first read.
 */
@OptIn(ExperimentalForeignApi::class)
class StoreWiringTest {
    private val directory = "${NSTemporaryDirectory()}shared-store-${NSUUID().UUIDString}"

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(directory, null)
    }

    @Test
    fun startupReadOpensTheDatabaseOnlyWhenRun() = runTest {
        val store = createCashbackStore(directory)
        assertFalse(NSFileManager.defaultManager.fileExistsAtPath(directory), "the factory must do no file-system work")

        warmUpStore(store)

        assertTrue(NSFileManager.defaultManager.fileExistsAtPath("$directory/cashback.db"))
        assertEquals(emptyList(), store.banks().first())
    }
}
