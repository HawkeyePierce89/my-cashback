@file:OptIn(ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.banks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.StoredRule
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.recoverReads
import ws.karmanov.mycashback.ui.common.toUiMessage
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.overview.MonthChoice

/**
 * The rename dialog.
 *
 * @property text the new name as typed.
 * @property error why the last attempt failed (an empty name, or [UiMessage.BankNameTaken] naming the
 *   other bank), shown inline until the text changes.
 * @property saving a rename is running.
 */
data class RenameDialogState(
    val text: String,
    val error: UiMessage? = null,
    val saving: Boolean = false,
)

/**
 * What the bank screen shows.
 *
 * @property bank the bank, null until it is loaded.
 * @property month the shown month.
 * @property currentMonth the session's current month; the shown month is it or the one after it.
 * @property nextMonthAvailable whether this bank has rules in the month after [currentMonth], so the
 *   month switch is shown.
 * @property rules the bank's rules for [month]: the base rate first, then by title.
 * @property loaded the first rule list of the shown month has arrived.
 * @property rename the rename dialog, null while it is closed.
 * @property confirmDelete the delete-bank confirmation is shown.
 * @property message something to tell the user, until [BankDetailHolder.messageShown].
 */
data class BankDetailState(
    val bank: Bank? = null,
    val month: YearMonth,
    val currentMonth: YearMonth,
    val nextMonthAvailable: Boolean = false,
    val rules: List<StoredRule> = emptyList(),
    val loaded: Boolean = false,
    val rename: RenameDialogState? = null,
    val confirmDelete: Boolean = false,
    val message: UiMessage? = null,
) {
    /** Which of the two months is shown. */
    val monthChoice: MonthChoice get() = if (month == currentMonth) MonthChoice.CURRENT else MonthChoice.NEXT
}

/** One-off outcomes of the bank screen. */
sealed interface BankDetailEvent {
    /** The bank was deleted (here or elsewhere): the screen closes. Emitted once. */
    data object Closed : BankDetailEvent
}

/**
 * The state and intents of the bank screen: the rules of bank [bankId] for a month, rule deletes,
 * the bank rename and the bank delete.
 *
 * The shown month follows the overview's rule: the current month unless the user picked the next
 * one, which is offered only while this bank has rules in it. It falls back to the current month
 * when the next month loses this bank's last rule while shown, and when the current month moves
 * past it.
 *
 * The screen closes ([BankDetailEvent.Closed]) after a confirmed delete and whenever the bank
 * disappears. Store failures never crash: they set [BankDetailState.message], once per failure
 * streak, and every read is subscribed again after a backoff ([recoverReads]).
 *
 * @param month the month to start on, such as the overview's shown month. It is used when it is
 *   the month after the current one and this bank has rules in it; otherwise the screen starts on
 *   the current month.
 */
class BankDetailHolder(
    private val store: CashbackStore,
    private val session: AppSession,
    private val scope: CoroutineScope,
    private val bankId: BankId,
    month: YearMonth? = null,
) {
    private val _state = MutableStateFlow(
        session.currentMonth.value.let { BankDetailState(month = it, currentMonth = it) },
    )

    /** The screen state. */
    val state: StateFlow<BankDetailState> = _state.asStateFlow()

    private val outcome = MutableStateFlow<BankDetailEvent?>(null)

    /**
     * The outcome of the screen, once there is one. It is set once and kept for the life of the
     * holder, so a collector that starts later (the screen comes back on top) still gets it.
     */
    val events: Flow<BankDetailEvent> = outcome.filterNotNull()

    /** The month the user picked; null follows the current month. */
    private val selectedMonth = MutableStateFlow(month?.takeIf { it == session.currentMonth.value.plusMonth() })

    /** The shown month as last resolved, null before the first resolution. */
    private val shownMonth = MutableStateFlow<YearMonth?>(null)

    init {
        store.bank(bankId)
            .recoverReads(onFailure = ::reportFailure)
            .onEach { bank -> if (bank == null) close() else _state.update { it.copy(bank = bank) } }
            .launchIn(scope)
        resolveShownMonth().launchIn(scope)
        rulesOfShownMonth().launchIn(scope)
    }

    /** Shows the current month or, when this bank has rules in it, the next one. */
    fun selectMonth(choice: MonthChoice) {
        selectedMonth.value = when (choice) {
            MonthChoice.CURRENT -> null
            MonthChoice.NEXT -> if (_state.value.nextMonthAvailable) session.currentMonth.value.plusMonth() else null
        }
    }

    /** What "add a rule" starts with: this bank and the shown month. Null until the bank is loaded. */
    fun addPrefill(): AddPrefill? = _state.value.bank?.let { AddPrefill(it.name, _state.value.month) }

    /** Deletes rule [id]. A rule that is already gone counts as deleted. */
    fun deleteRule(id: RuleId) {
        scope.launch {
            when (val result = guarded { store.deleteRule(id) } ?: return@launch) {
                is StoreResult.Ok -> Unit
                is StoreResult.Err -> if (result.error !is StoreError.RuleNotFound) {
                    _state.update { it.copy(message = result.error.toUiMessage()) }
                }
            }
        }
    }

    /** Opens the rename dialog with the current name. */
    fun startRename() {
        val bank = _state.value.bank ?: return
        _state.update { it.copy(rename = RenameDialogState(text = bank.name)) }
    }

    /** The new name changed; the inline error goes away. */
    fun onRenameTextChange(text: String) =
        _state.update { state -> state.copy(rename = state.rename?.copy(text = text, error = null)) }

    /**
     * Renames the bank to the typed name. Success closes the dialog; an empty or taken name keeps it
     * open with an inline error.
     */
    fun confirmRename() {
        val dialog = _state.value.rename ?: return
        if (dialog.saving) return
        _state.update { it.copy(rename = dialog.copy(saving = true, error = null)) }
        scope.launch {
            val result = guarded { store.renameBank(bankId, dialog.text) }
            _state.update { state ->
                val open = state.rename ?: return@update state
                when (result) {
                    null -> state.copy(rename = open.copy(saving = false))
                    is StoreResult.Ok -> state.copy(bank = result.value, rename = null)
                    is StoreResult.Err -> state.copy(rename = open.copy(saving = false, error = result.error.toUiMessage()))
                }
            }
        }
    }

    /** Closes the rename dialog without renaming. */
    fun cancelRename() = _state.update { it.copy(rename = null) }

    /** Asks for the delete-bank confirmation. */
    fun requestDeleteBank() = _state.update { it.copy(confirmDelete = true) }

    /** The user kept the bank. */
    fun cancelDeleteBank() = _state.update { it.copy(confirmDelete = false) }

    /** The user confirmed: deletes the bank with all its rules and closes the screen. */
    fun confirmDeleteBank() {
        if (!_state.value.confirmDelete) return
        _state.update { it.copy(confirmDelete = false) }
        scope.launch {
            when (val result = guarded { store.deleteBank(bankId) } ?: return@launch) {
                is StoreResult.Ok -> close()
                is StoreResult.Err ->
                    if (result.error is StoreError.BankNotFound) {
                        close()
                    } else {
                        _state.update { it.copy(message = result.error.toUiMessage()) }
                    }
            }
        }
    }

    /** The [BankDetailState.message] has been shown. */
    fun messageShown() = _state.update { it.copy(message = null) }

    /**
     * Resolves the shown month from the current month, this bank's months with rules and the
     * selection, and clears a selection that no longer applies.
     */
    private fun resolveShownMonth(): Flow<Unit> {
        val availability = session.currentMonth.flatMapLatest { current ->
            store.monthsWithRulesFlow(current, bankId)
                .map<Set<YearMonth>, Set<YearMonth>?> { it }
                // A failed first read still resolves the shown month, so the bank's rules are read;
                // null marks the months as unknown rather than empty.
                .recoverReads(fallback = { null }, onFailure = ::reportFailure)
                .map { months -> current to months }
        }
        return combine(availability, selectedMonth) { (current, months), selected ->
            val next = current.plusMonth()
            val nextAvailable = months != null && next in months
            val shown = if (selected == next && nextAvailable) next else current
            // The current month moved past the selection, or the next month lost its last rule. While
            // the months are unknown, a selected next month is kept, so it is shown once they are read.
            val selectionStale = selected != next || months != null
            if (selected != null && selected != shown && selectionStale) selectedMonth.compareAndSet(selected, null)
            shownMonth.value = shown
            _state.update {
                // A new month starts unloaded, so one month's rules never show under another's title.
                val loaded = it.loaded && it.month == shown
                it.copy(month = shown, currentMonth = current, nextMonthAvailable = nextAvailable, loaded = loaded)
            }
        }
    }

    /** The bank's rules of the shown month. */
    private fun rulesOfShownMonth(): Flow<*> =
        shownMonth.filterNotNull()
            .distinctUntilChanged()
            .flatMapLatest { month ->
                store.bankRules(bankId, month)
                    .recoverReads(onFailure = ::reportFailure)
                    .onEach { rules ->
                        _state.update {
                            // Ignore the rules of a month that is no longer shown.
                            if (month != it.month) it else it.copy(rules = rules, loaded = true)
                        }
                    }
            }

    /** Runs a store write; an unexpected failure becomes [UiMessage.StorageFailure] and gives null. */
    private suspend fun <T> guarded(write: suspend () -> T): T? =
        try {
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportFailure()
            null
        }

    private fun close() {
        outcome.compareAndSet(null, BankDetailEvent.Closed)
    }

    private fun reportFailure() {
        _state.update { it.copy(message = UiMessage.StorageFailure) }
    }
}
