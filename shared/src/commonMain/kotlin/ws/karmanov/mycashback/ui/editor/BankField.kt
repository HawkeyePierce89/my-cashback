package ws.karmanov.mycashback.ui.editor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.searchFold
import ws.karmanov.mycashback.ui.common.recoverReads

/**
 * What the bank field shows.
 *
 * @property text the name as typed; a name no bank has yet is allowed and creates the bank on save.
 * @property suggestions the known banks whose name contains [text] (both in [searchFold] form), most
 *   recently used first; every bank while [text] is blank.
 */
data class BankFieldState(
    val text: String = "",
    val suggestions: List<Bank> = emptyList(),
) {
    /** No name is typed, so nothing can be saved. */
    val isBlank: Boolean get() = text.isBlank()
}

/**
 * The bank input of the rule editor and of the import confirmation, with suggestions from
 * [CashbackStore.banks].
 *
 * @param initial the preloaded or prefilled name.
 * @param onFailure called once per failure streak when the bank list cannot be read; the suggestions
 *   keep their last value and the list is read again after a backoff.
 */
class BankField(
    store: CashbackStore,
    scope: CoroutineScope,
    initial: String = "",
    onFailure: () -> Unit,
) {
    private val _text = MutableStateFlow(initial)

    /** The name as typed. */
    val text: StateFlow<String> = _text.asStateFlow()

    private val banks = store.banks()
        .recoverReads(onFailure = onFailure)
        .onStart { emit(emptyList()) }

    /** The field state. */
    val state: StateFlow<BankFieldState> = combine(_text, banks) { text, banks ->
        BankFieldState(text, suggestionsFor(text, banks))
    }.stateIn(scope, SharingStarted.Eagerly, BankFieldState(initial))

    /** The user typed [text]. */
    fun onTextChange(text: String) {
        _text.value = text
    }

    /** The user picked [bank] from the suggestions. */
    fun pick(bank: Bank) = onTextChange(bank.name)

    private fun suggestionsFor(text: String, banks: List<Bank>): List<Bank> {
        val folded = searchFold(text)
        return if (folded.isEmpty()) banks else banks.filter { folded in searchFold(it.name) }
    }
}
