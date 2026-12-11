@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenshotInboxTest {
    private val a = listOf<Screenshot>(FakeScreenshot("a"))
    private val b = listOf<Screenshot>(FakeScreenshot("b1"), FakeScreenshot("b2"))
    private val c = listOf<Screenshot>(FakeScreenshot("c"))

    @Test
    fun listsOfferedBeforeCollectionAreKeptInOrder() = runTest {
        val inbox = ScreenshotInbox()
        inbox.offer(a)
        inbox.offer(b)

        val received = mutableListOf<List<Screenshot>>()
        backgroundScope.launch { inbox.delivered.collect { received += it } }
        runCurrent()
        assertEquals(listOf(a, b), received)

        inbox.offer(c)
        runCurrent()
        assertEquals(listOf(a, b, c), received)
    }

    @Test
    fun aLaterCollectorGetsNoReplay() = runTest {
        val inbox = ScreenshotInbox()
        inbox.offer(a)
        val first = mutableListOf<List<Screenshot>>()
        val firstJob = backgroundScope.launch { inbox.delivered.collect { first += it } }
        runCurrent()
        firstJob.cancel()
        runCurrent()

        val later = mutableListOf<List<Screenshot>>()
        backgroundScope.launch { inbox.delivered.collect { later += it } }
        runCurrent()
        assertEquals(listOf(a), first)
        assertEquals(emptyList(), later, "a list is delivered once")

        inbox.offer(b)
        runCurrent()
        assertEquals(listOf(b), later)
        assertEquals(listOf(a), first)
    }
}
