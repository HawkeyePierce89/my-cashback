@file:OptIn(ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.editor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import ws.karmanov.mycashback.core.month.importMonthChoice
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.overview.MonthChoice

/**
 * What the month field shows.
 *
 * @property current the session's current month, the first choice.
 * @property selected the selected month, current or next; null when nothing is selected, which
 *   blocks saving.
 * @property pickedByHand the user picked the month (or it was prefilled or preloaded), so the default
 *   is no longer applied.
 * @property monthExpired the selected month became a past month; the user must pick again.
 */
data class MonthFieldState(
    val current: YearMonth,
    val selected: YearMonth?,
    val pickedByHand: Boolean = false,
    val monthExpired: Boolean = false,
) {
    /** The month after [current], the second choice. */
    val next: YearMonth get() = current.plusMonth()

    /** The months the user may pick from: current and next. */
    val choices: List<YearMonth> get() = listOf(current, next)

    /** Which of the two months is selected, or null when none is. */
    val selectedChoice: MonthChoice?
        get() = when (selected) {
            current -> MonthChoice.CURRENT
            next -> MonthChoice.NEXT
            else -> null
        }
}

/**
 * The month input of the rule editor and of the import confirmation: the current month or the next.
 *
 * Unless the month was picked by hand, the selection is the default of [importMonthChoice] for the
 * bank in [bankName], re-evaluated whenever the bank changes. When the session's current month moves:
 * - a selection that is still writable (the new current month or the one after) is kept;
 * - an expired selection is cleared and [MonthFieldState.monthExpired] is set; the default is not
 *   re-applied, and saving stays blocked until the user picks a month explicitly.
 *
 * @param initial a prefilled or preloaded month; it counts as picked by hand. A month that is not
 *   writable is treated as expired.
 * @param bankName the bank the default is computed for, as typed.
 * @param onFailure called when the store cannot tell whether the bank has rules; the selection is kept.
 */
class MonthField(
    private val store: CashbackStore,
    private val session: AppSession,
    scope: CoroutineScope,
    initial: YearMonth? = null,
    bankName: Flow<String>,
    private val onFailure: () -> Unit,
) {
    private val _state = MutableStateFlow(initialState(session.currentMonth.value, initial))

    /** The field state. */
    val state: StateFlow<MonthFieldState> = _state.asStateFlow()

    init {
        session.currentMonth
            .onEach(::onCurrentMonth)
            .launchIn(scope)
        bankName
            .distinctUntilChanged()
            .mapLatest(::applyDefault)
            .launchIn(scope)
    }

    /** The user picked [month], which must be the current or the next month. */
    fun pick(month: YearMonth) {
        _state.update {
            require(month in it.choices) { "Month $month is not one of ${it.choices}" }
            it.copy(selected = month, pickedByHand = true, monthExpired = false)
        }
    }

    /**
     * Sets the month of a rule loaded after the field was created (the edited rule). Like an
     * `initial` month it counts as picked by hand, so the default is not applied, and a month that
     * is not writable is treated as expired.
     */
    fun preload(month: YearMonth) {
        _state.update { initialState(it.current, month) }
    }

    /** The user picked the current or the next month. */
    fun pick(choice: MonthChoice) {
        val state = _state.value
        pick(if (choice == MonthChoice.CURRENT) state.current else state.next)
    }

    private fun onCurrentMonth(current: YearMonth) {
        _state.update {
            val writable = it.selected == null || it.selected == current || it.selected == current.plusMonth()
            if (writable) {
                it.copy(current = current)
            } else {
                it.copy(current = current, selected = null, monthExpired = true)
            }
        }
    }

    /** Selects the default month for [bank], unless the month was picked by hand or has expired. */
    private suspend fun applyDefault(bank: String) {
        if (!followsDefault(_state.value)) return
        val today = session.today.value
        val hasRules = if (bank.isBlank()) {
            false
        } else {
            try {
                store.bankHasRules(bank, _state.value.current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFailure()
                return
            }
        }
        val choice = importMonthChoice(today, hasRules)
        _state.update {
            // The user may have picked a month, or the month may have changed, while the store answered.
            if (!followsDefault(it) || choice.choices.first() != it.current) it else it.copy(selected = choice.default)
        }
    }

    private fun followsDefault(state: MonthFieldState): Boolean = !state.pickedByHand && !state.monthExpired

    private companion object {
        fun initialState(current: YearMonth, initial: YearMonth?): MonthFieldState = when (initial) {
            null -> MonthFieldState(current, selected = current)
            current, current.plusMonth() -> MonthFieldState(current, selected = initial, pickedByHand = true)
            else -> MonthFieldState(current, selected = null, pickedByHand = true, monthExpired = true)
        }
    }
}
