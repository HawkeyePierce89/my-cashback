package ws.karmanov.mycashback.ui.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.yearMonth
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.ui.common.UiMessage

/** How often [AppSession.watchDayChange] looks at the date while the app is in the foreground. */
const val DAY_CHANGE_CHECK_MILLIS: Long = 60_000

/**
 * The app-wide date state and the past-month cleanup.
 *
 * [onForeground] runs on app start and on every return to the foreground, and [watchDayChange]
 * repeats it every minute while the app stays in the foreground. Consumers that only need
 * the month observe [currentMonth]; consumers that need to know what the cleanup deleted wait until
 * [cleanedMonth] equals [currentMonth].
 */
class AppSession(
    private val store: CashbackStore,
    private val clock: AppClock,
    private val scope: CoroutineScope,
) {
    private val _today = MutableStateFlow(clock.today())
    private val _currentMonth = MutableStateFlow(_today.value.yearMonth)
    private val _cleanedMonth = MutableStateFlow<YearMonth?>(null)
    private val _messages = Channel<UiMessage>(Channel.BUFFERED)

    private var cleanup: Job? = null
    private var cleaningMonth: YearMonth? = null

    /** Today's date as of the last [onForeground] (or creation). */
    val today: StateFlow<LocalDate> = _today.asStateFlow()

    /** The month of [today]: the first writable month. */
    val currentMonth: StateFlow<YearMonth> = _currentMonth.asStateFlow()

    /**
     * The month for which [CashbackStore.deletePastMonths] last finished successfully, or null
     * before the first successful cleanup.
     */
    val cleanedMonth: StateFlow<YearMonth?> = _cleanedMonth.asStateFlow()

    /** Messages for the user, such as [UiMessage.StorageFailure] when the cleanup fails. Single consumer. */
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    /**
     * Refreshes [today] and [currentMonth] first, then deletes the rules of the months before the
     * current one, and only after that succeeds sets [cleanedMonth]. A failed cleanup emits
     * [UiMessage.StorageFailure], leaves [cleanedMonth] unchanged and is retried on the next call.
     *
     * Idempotent: once the current month is cleaned, or while its cleanup runs, a call on the same
     * month starts nothing.
     */
    fun onForeground() {
        val date = clock.today()
        val month = date.yearMonth
        _today.value = date
        _currentMonth.value = month
        if (_cleanedMonth.value == month) return
        if (cleaningMonth == month && cleanup?.isActive == true) return
        cleaningMonth = month
        cleanup = scope.launch {
            try {
                store.deletePastMonths(month)
                // A newer month may have started its own cleanup meanwhile; only that one may finish it.
                if (_currentMonth.value == month) _cleanedMonth.value = month
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.send(UiMessage.StorageFailure)
            }
        }
    }

    /**
     * Calls [onForeground] every [DAY_CHANGE_CHECK_MILLIS] until cancelled, so the date crossing
     * midnight and the month changing are noticed while the app stays open. The caller runs it
     * only while the app is in the foreground. [onForeground] is idempotent, so a check on the same
     * day does nothing.
     */
    suspend fun watchDayChange(): Nothing {
        while (true) {
            delay(DAY_CHANGE_CHECK_MILLIS)
            onForeground()
        }
    }
}
