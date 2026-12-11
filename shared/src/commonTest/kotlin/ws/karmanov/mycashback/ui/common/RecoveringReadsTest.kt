@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RecoveringReadsTest {
    /**
     * A read that fails while [failing] is set, and otherwise emits [value] and then waits for the
     * next [failing] change, failing when it is set again (like a query flow whose re-read fails).
     */
    private class FlakyRead {
        val failing = MutableStateFlow(false)
        var value = 0
        val subscriptions = mutableListOf<Long>()

        fun reads(clock: () -> Long): Flow<Int> = flow {
            subscriptions += clock()
            if (failing.value) error("read failed (test)")
            emit(value)
            failing.collect { if (it) error("re-read failed (test)") }
        }
    }

    private fun TestScope.collect(read: FlakyRead, onFailure: () -> Unit, fallback: (() -> Int)? = null): List<Int> {
        val values = mutableListOf<Int>()
        read.reads { currentTime }
            .recoverReads(fallback, onFailure)
            .onEach { values += it }
            .launchIn(backgroundScope)
        runCurrent()
        return values
    }

    @Test
    fun theBackoffDoublesFromOneSecondAndIsCappedAtThirtySeconds() {
        assertEquals(listOf(1_000L, 2_000, 4_000, 8_000, 16_000, 30_000, 30_000, 30_000), (0..7).map(::readRetryDelay))
    }

    @Test
    fun aFailureStreakReportsOnceAndRetriesWithBackoff() = runTest {
        val read = FlakyRead()
        read.failing.value = true
        var failures = 0
        val values = collect(read, onFailure = { failures++ })

        advanceTimeBy(1_000 + 2_000 + 4_000 + 8_000 + 16_000 + 30_000 + 30_000 + 1)
        runCurrent()
        assertEquals(1, failures, "one report for the whole streak")
        assertEquals(listOf(0L, 1_000, 3_000, 7_000, 15_000, 31_000, 61_000, 91_000), read.subscriptions)
        assertTrue(values.isEmpty())

        read.failing.value = false
        read.value = 7
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(listOf(7), values)
        assertEquals(1, failures)
    }

    @Test
    fun aValueEndsTheStreakSoTheNextFailureReportsAgainAfterOneSecond() = runTest {
        val read = FlakyRead()
        read.failing.value = true
        var failures = 0
        val values = collect(read, onFailure = { failures++ })
        advanceTimeBy(1_000 + 2_000 + 1)
        read.failing.value = false
        read.value = 1
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(listOf(1), values)

        // The live read fails: a new streak, reported again, retried after 1 s.
        val failedAt = currentTime
        read.failing.value = true
        runCurrent()
        assertEquals(2, failures)
        read.failing.value = false
        read.value = 2
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(1, 2), values)
        assertEquals(failedAt + 1_000, read.subscriptions.last())
    }

    @Test
    fun theFallbackIsEmittedOnceBeforeTheFirstValueOnly() = runTest {
        val read = FlakyRead()
        read.failing.value = true
        var failures = 0
        val values = collect(read, onFailure = { failures++ }, fallback = { -1 })
        advanceTimeBy(1_000 + 2_000 + 1)
        assertEquals(listOf(-1), values, "one fallback for the streak")

        read.failing.value = false
        read.value = 5
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(listOf(-1, 5), values)

        // After a value, a failure keeps the last value: no fallback.
        read.failing.value = true
        runCurrent()
        assertEquals(2, failures)
        assertEquals(listOf(-1, 5), values)
    }

    @Test
    fun aCancellationOfTheUpstreamIsNotCaught() = runTest {
        var failures = 0
        val read = flow<Int> { throw CancellationException("cancelled (test)") }
        assertFailsWith<CancellationException> { read.recoverReads { failures++ }.collect() }
        assertEquals(0, failures)
    }

    @Test
    fun aFailureOfTheCollectorIsNotRetried() = runTest {
        var failures = 0
        var subscriptions = 0
        val read = flow {
            subscriptions++
            emit(1)
        }
        assertFailsWith<IllegalStateException> {
            read.recoverReads { failures++ }.collect { error("collector failed (test)") }
        }
        assertEquals(0, failures)
        assertEquals(1, subscriptions)
    }

    @Test
    fun twoCollectorsKeepTheirOwnStreaks() = runTest {
        val read = FlakyRead()
        read.failing.value = true
        var failures = 0
        val recovering = read.reads { currentTime }.recoverReads { failures++ }
        val first = mutableListOf<Int>()
        backgroundScope.launch { recovering.toList(first) }
        runCurrent()
        advanceTimeBy(1_000 + 2_000 + 1)
        val second = mutableListOf<Int>()
        backgroundScope.launch { recovering.toList(second) }
        runCurrent()
        assertEquals(2, failures, "each collector reports its own streak")
    }
}
