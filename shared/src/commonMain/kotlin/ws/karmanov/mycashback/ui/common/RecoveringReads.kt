package ws.karmanov.mycashback.ui.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen

/** The wait before the first re-subscription after a failed read. */
const val READ_RETRY_FIRST_MILLIS: Long = 1_000

/** The longest wait between two re-subscriptions. */
const val READ_RETRY_MAX_MILLIS: Long = 30_000

/**
 * Keeps a store read alive across failures.
 *
 * When the upstream fails, [onFailure] is called once for the failure streak, and the upstream is
 * subscribed again after a backoff of 1 s, 2 s, 4 s and so on, capped at [READ_RETRY_MAX_MILLIS]. A
 * value delivered after that ends the streak: the next failure reports again and waits 1 s again.
 *
 * Only failures of the upstream are recovered; a failure of the collector propagates. A
 * [CancellationException] and a non-[Exception] throwable are never caught.
 *
 * @param fallback when set, a failure before the first value also emits its value once, so a
 *   consumer that waits for a first value (the shown month waits for the months with rules) goes on
 *   while the read is retried. A failure after a value keeps the last value instead.
 */
fun <T> Flow<T>.recoverReads(fallback: (() -> T)? = null, onFailure: () -> Unit): Flow<T> {
    val upstream = this
    return flow {
        // Per collection, so two collectors of the same flow keep their own streaks.
        var failures = 0
        var delivered = false
        val recovering = upstream
            .onEach {
                failures = 0
                delivered = true
            }
            .retryWhen { cause, _ ->
                if (cause is CancellationException || cause !is Exception) return@retryWhen false
                if (failures == 0) {
                    onFailure()
                    if (!delivered && fallback != null) emit(fallback())
                }
                delay(readRetryDelay(failures))
                failures++
                true
            }
        emitAll(recovering)
    }
}

/** The wait before re-subscribing after [failures] consecutive failed attempts (0 for the first). */
internal fun readRetryDelay(failures: Int): Long =
    (READ_RETRY_FIRST_MILLIS shl failures.coerceIn(0, 5)).coerceAtMost(READ_RETRY_MAX_MILLIS)
