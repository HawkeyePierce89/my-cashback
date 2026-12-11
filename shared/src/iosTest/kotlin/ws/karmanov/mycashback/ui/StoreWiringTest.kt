package ws.karmanov.mycashback.ui

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Builds the app container through the real iOS factory, as linked into `:shared`.
 *
 * It proves that `:shared`'s iOS binaries link against SQLite and that neither the factory nor the
 * container does file-system work before the first read.
 */
@OptIn(ExperimentalForeignApi::class)
class StoreWiringTest {
    private val directory = "${NSTemporaryDirectory()}shared-store-${NSUUID().UUIDString}"

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(directory, null)
    }

    @Test
    fun theContainerOpensTheDatabaseOnlyOnTheFirstRead() = runTest {
        val container = createIosAppContainer(directory)
        assertFalse(NSFileManager.defaultManager.fileExistsAtPath(directory), "the container must do no file-system work")
        assertNull(container.screenshotSource, "the iOS app has no screenshot source in this stage")

        assertEquals(emptyList(), container.store.banks().first())

        assertTrue(NSFileManager.defaultManager.fileExistsAtPath("$directory/cashback.db"))
    }
}
