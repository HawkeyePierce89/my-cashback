@file:OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)

package ws.karmanov.mycashback.ui.overview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryGroup
import ws.karmanov.mycashback.data.MonthOverview
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.recoverReads

/** How long the search waits after the last keystroke before it queries the store. */
const val SEARCH_DEBOUNCE_MILLIS: Long = 300

/** The two months the overview can show: the current one and the one after it. */
enum class MonthChoice { CURRENT, NEXT }

/**
 * What the overview screen shows.
 *
 * @property month the shown month.
 * @property currentMonth the session's current month; the shown month is it or the one after it.
 * @property nextMonthAvailable whether the month after [currentMonth] has rules, so the month switch
 *   is shown.
 * @property query the search text as typed; the shown groups follow it after a debounce.
 * @property groups the category groups of [month] that match the applied query.
 * @property banksWithoutRules the banks with no rule in [month] (the hint); not filtered by the query.
 * @property isEmpty there are no banks at all (the empty state); meaningful once [banksLoaded].
 * @property noResults a non-blank query matched no group.
 * @property banksLoaded the bank list (which decides [isEmpty]) has arrived.
 * @property monthLoaded the overview of the shown month has arrived; a new shown month starts unloaded.
 * @property firstLoadDone [loaded] has been true at least once; the screen shows only its title bar
 *   before that, so neither the empty state nor the list is shown on a guess.
 * @property message something to tell the user, until [OverviewHolder.messageShown].
 */
data class OverviewState(
    val month: YearMonth,
    val currentMonth: YearMonth,
    val nextMonthAvailable: Boolean = false,
    val query: String = "",
    val groups: List<CategoryGroup> = emptyList(),
    val banksWithoutRules: List<Bank> = emptyList(),
    val isEmpty: Boolean = false,
    val noResults: Boolean = false,
    val banksLoaded: Boolean = false,
    val monthLoaded: Boolean = false,
    val firstLoadDone: Boolean = false,
    val message: UiMessage? = null,
) {
    /** Both reads have delivered: the bank list and the overview of the shown month. */
    val loaded: Boolean get() = banksLoaded && monthLoaded

    /** Which of the two months is shown. */
    val monthChoice: MonthChoice get() = if (month == currentMonth) MonthChoice.CURRENT else MonthChoice.NEXT
}

/** What the add flow starts with: a bank and a month chosen in advance, or none. */
data class AddPrefill(val bankName: String? = null, val month: YearMonth? = null)

/** Where "add" leads. */
sealed interface AddDecision {
    val prefill: AddPrefill

    /** A screenshot source exists: the user chooses between an import and manual entry. */
    data class ChooseSource(override val prefill: AddPrefill) : AddDecision

    /** No screenshot source: the manual editor opens directly. */
    data class ManualEditor(override val prefill: AddPrefill) : AddDecision
}

/**
 * The state and intents of the overview (the start screen).
 *
 * The shown month is the session's current month unless the user picked the next one (or an import
 * asked for it through [showMonth]). It falls back to the current month when the next month loses
 * its last rule while shown, and when the current month moves past it.
 *
 * Store failures never crash: they set [OverviewState.message] to [UiMessage.StorageFailure], once
 * per failure streak, and every read is subscribed again after a backoff ([recoverReads]).
 *
 * @param hasScreenshotSource whether imports are available, which decides where "add" leads.
 */
class OverviewHolder(
    private val store: CashbackStore,
    private val session: AppSession,
    scope: CoroutineScope,
    private val hasScreenshotSource: Boolean,
) {
    private val _state = MutableStateFlow(
        session.currentMonth.value.let { OverviewState(month = it, currentMonth = it) },
    )

    /** The screen state. */
    val state: StateFlow<OverviewState> = _state.asStateFlow()

    /** The month the user (or an import) asked for; null follows the current month. */
    private val selectedMonth = MutableStateFlow<YearMonth?>(null)

    /** The search text as typed. */
    private val queryInput = MutableStateFlow("")

    /** The shown month as last resolved, null before the first resolution. */
    private val shownMonth = MutableStateFlow<YearMonth?>(null)

    init {
        resolveShownMonth().launchIn(scope)
        overviewOfShownMonth().launchIn(scope)
        store.banks()
            .recoverReads(onFailure = ::reportFailure)
            .onEach { banks -> _state.update { it.copy(isEmpty = banks.isEmpty(), banksLoaded = true).withFirstLoad() } }
            .launchIn(scope)
    }

    /** Sets the search text. The store is queried [SEARCH_DEBOUNCE_MILLIS] after the last change. */
    fun onQueryChange(query: String) {
        queryInput.value = query
        _state.update { it.copy(query = query) }
    }

    /** Clears the search at once, without waiting for the debounce. */
    fun clearQuery() = onQueryChange("")

    /** Shows the current month or, when it has rules, the next one. */
    fun selectMonth(choice: MonthChoice) {
        val current = session.currentMonth.value
        selectedMonth.value = when (choice) {
            MonthChoice.CURRENT -> null
            MonthChoice.NEXT -> current.plusMonth()
        }
    }

    /**
     * Shows [month], as asked after an import is saved. A month other than the current one and the
     * next one shows the current month. The next month is shown once its rules are visible to the
     * overview, even if the store reports them a moment after this call.
     */
    fun showMonth(month: YearMonth) {
        selectedMonth.value = month
    }

    /** Where "add" leads: the source chooser when imports are available, otherwise the manual editor. */
    fun onAddClicked(): AddDecision = addDecision(AddPrefill())

    /** "Add" for a bank from the hint: prefilled with [bank] and the shown month. */
    fun onAddForBank(bank: Bank): AddDecision = addDecision(AddPrefill(bank.name, _state.value.month))

    /** The [OverviewState.message] has been shown. */
    fun messageShown() {
        _state.update { it.copy(message = null) }
    }

    private fun addDecision(prefill: AddPrefill): AddDecision =
        if (hasScreenshotSource) AddDecision.ChooseSource(prefill) else AddDecision.ManualEditor(prefill)

    /**
     * Resolves the shown month from the current month, the months with rules and the selection, and
     * clears a selection that no longer applies.
     */
    private fun resolveShownMonth(): Flow<Unit> {
        val availability = session.currentMonth.flatMapLatest { current ->
            store.monthsWithRulesFlow(current)
                // A failed first read still resolves the shown month, so the overview is read instead
                // of the screen staying blank while the months are retried.
                .recoverReads(fallback = { emptySet() }, onFailure = ::reportFailure)
                .map { months -> current to months }
        }
        return combine(availability, selectedMonth) { (current, months), selected ->
            val next = current.plusMonth()
            val nextAvailable = next in months
            var selection = selected
            // The current month moved to or past the selection, or the selection was never writable.
            if (selection != null && selection != next) {
                selectedMonth.compareAndSet(selection, null)
                selection = null
            }
            // The next month lost its last rule while shown. A selection not yet shown (an import
            // whose rules the store has not reported yet) is kept.
            if (selection == next && !nextAvailable && shownMonth.value == next) {
                selectedMonth.compareAndSet(selection, null)
                selection = null
            }
            val shown = if (selection == next && nextAvailable) next else current
            shownMonth.value = shown
            _state.update {
                // A new month starts unloaded, so the screen never shows one month's lines under another's title.
                val monthLoaded = it.monthLoaded && it.month == shown
                it.copy(month = shown, currentMonth = current, nextMonthAvailable = nextAvailable, monthLoaded = monthLoaded)
            }
        }
    }

    /** The overview of the shown month for the debounced query. */
    private fun overviewOfShownMonth(): Flow<*> {
        val appliedQuery = queryInput
            .debounce { if (it.isEmpty()) 0 else SEARCH_DEBOUNCE_MILLIS }
            .distinctUntilChanged()
        return combine(shownMonth.filterNotNull(), appliedQuery) { month, query -> month to query }
            .distinctUntilChanged()
            .flatMapLatest { (month, query) ->
                store.overview(month, query)
                    .recoverReads(onFailure = ::reportFailure)
                    .onEach { overview -> show(overview, query) }
            }
    }

    private fun show(overview: MonthOverview, query: String) {
        _state.update {
            // Ignore an overview of a month that is no longer shown.
            if (overview.month != it.month) return@update it
            it.copy(
                groups = overview.groups,
                banksWithoutRules = overview.banksWithoutRules,
                noResults = query.isNotBlank() && overview.groups.isEmpty(),
                monthLoaded = true,
            ).withFirstLoad()
        }
    }

    private fun OverviewState.withFirstLoad(): OverviewState = if (loaded && !firstLoadDone) copy(firstLoadDone = true) else this

    private fun reportFailure() {
        _state.update { it.copy(message = UiMessage.StorageFailure) }
    }
}
