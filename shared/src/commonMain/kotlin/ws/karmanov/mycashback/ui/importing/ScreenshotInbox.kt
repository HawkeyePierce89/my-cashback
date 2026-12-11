package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Screenshots delivered from outside the app, waiting for the [ImportSession]. Both platform sources
 * expose it as [ScreenshotSource.delivered]; the share target offers to it.
 *
 * A hot, buffered stream with no replay: a list offered before anyone collects is kept until it is
 * collected, and each list is delivered once, to one collector, never again to a later one.
 */
class ScreenshotInbox {
    private val channel = Channel<List<Screenshot>>(Channel.UNLIMITED)

    /** The offered lists, in order. Each list is received by one collector only. */
    val delivered: Flow<List<Screenshot>> = channel.receiveAsFlow()

    /** Delivers [screenshots] as one import. Never suspends: the buffer is unbounded. */
    fun offer(screenshots: List<Screenshot>) {
        channel.trySend(screenshots)
    }
}
