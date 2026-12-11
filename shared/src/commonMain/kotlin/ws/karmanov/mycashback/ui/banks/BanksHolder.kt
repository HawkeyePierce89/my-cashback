package ws.karmanov.mycashback.ui.banks

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.recoverReads

/**
 * What the banks list shows.
 *
 * @property banks every bank, the most recently used first (the order of [CashbackStore.banks]).
 * @property loaded the first list has arrived.
 * @property message something to tell the user, until [BanksHolder.messageShown].
 */
data class BanksState(
    val banks: List<Bank> = emptyList(),
    val loaded: Boolean = false,
    val message: UiMessage? = null,
)

/**
 * The state of the banks list. A store failure sets [BanksState.message] to
 * [UiMessage.StorageFailure] instead of crashing, and the list is read again after a backoff.
 */
class BanksHolder(store: CashbackStore, scope: CoroutineScope) {
    private val _state = MutableStateFlow(BanksState())

    /** The screen state. */
    val state: StateFlow<BanksState> = _state.asStateFlow()

    init {
        store.banks()
            .recoverReads { _state.update { it.copy(message = UiMessage.StorageFailure) } }
            .onEach { banks -> _state.update { it.copy(banks = banks, loaded = true) } }
            .launchIn(scope)
    }

    /** The [BanksState.message] has been shown. */
    fun messageShown() = _state.update { it.copy(message = null) }
}
