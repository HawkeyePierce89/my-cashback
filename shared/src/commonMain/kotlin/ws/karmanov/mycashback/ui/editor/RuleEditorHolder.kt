@file:OptIn(ExperimentalCoroutinesApi::class)

package ws.karmanov.mycashback.ui.editor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.StoredRule
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.app.LeaveGuarded
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.toUiMessage
import ws.karmanov.mycashback.ui.overview.MonthChoice

/** What the rule editor does with a save. */
sealed interface RuleEditorMode {
    /** Adds a rule. */
    data object New : RuleEditorMode

    /** Replaces rule [ruleId]. */
    data class Edit(val ruleId: RuleId) : RuleEditorMode
}

/** One-off signals from the rule editor to its screen. */
sealed interface RuleEditorEvent {
    /** The rule was saved; the screen closes. */
    data object Saved : RuleEditorEvent

    /** The user may leave: nothing was changed, or the user agreed to discard the changes. */
    data object Leave : RuleEditorEvent
}

/**
 * What the rule editor shows.
 *
 * @property mode whether a save adds a rule or replaces the edited one.
 * @property loading the edited rule is being loaded; the fields are not ready yet.
 * @property replaces the rule, other than the edited one, that a save would replace (same bank, month
 *   and category), shown as a notice before saving; null when there is none.
 * @property originalGone the edited rule no longer exists (deleted by the past-month cleanup or
 *   elsewhere); saving is blocked and "save as new" is offered.
 * @property showErrors a save was tapped while something blocked it, so every blocker is shown inline.
 * @property dirty some input differs from the initial (prefilled or preloaded) values.
 * @property confirmLeave the user asked to leave with changes; the discard dialog is shown.
 * @property saving a save is running.
 * @property message something to tell the user, until [RuleEditorHolder.messageShown].
 */
data class RuleEditorState(
    val mode: RuleEditorMode,
    val loading: Boolean,
    val bank: BankFieldState,
    val month: MonthFieldState,
    val category: CategoryPicker,
    val percent: PercentField,
    val upTo: Boolean,
    val replaces: StoredRule? = null,
    val originalGone: Boolean = false,
    val showErrors: Boolean = false,
    val dirty: Boolean = false,
    val confirmLeave: Boolean = false,
    val saving: Boolean = false,
    val message: UiMessage? = null,
) {
    /** Every input is valid and nothing blocks a save. */
    val canSave: Boolean
        get() = !loading && !saving && !originalGone && !bank.isBlank && month.selected != null &&
            category.choice != null && percent.percent != null

    /** The blank bank name is shown as an error. */
    val bankError: Boolean get() = showErrors && bank.isBlank

    /** The missing month is shown as an error; an expired month keeps its own message instead. */
    val monthError: Boolean get() = showErrors && month.selected == null && !month.monthExpired

    /** The missing category is shown as an error under the category button. */
    val categoryError: Boolean get() = showErrors && category.choice == null
}

/**
 * The state and intents of the manual rule editor.
 *
 * - With [ruleId] null it adds a rule, optionally prefilled with [bankName] and [month] (a prefilled
 *   month counts as picked by hand). Otherwise it edits rule [ruleId], preloaded through
 *   [CashbackStore.rule]; the month default is not applied to an edit.
 * - A save calls [CashbackStore.saveManualRule] for a new rule and [CashbackStore.replaceRule] for an
 *   edit, and emits [RuleEditorEvent.Saved] on success. The save button is never disabled except
 *   while a save runs; a save that something blocks sets [RuleEditorState.showErrors], which reveals
 *   every blocker inline.
 * - Every back path calls [requestLeave]; [RuleEditorEvent.Leave] is emitted only when nothing was
 *   changed or after [confirmLeave].
 * - When the current month moves, an expired month is cleared and must be picked again (see
 *   [MonthField]). The edited rule is re-checked once the session's cleanup for the new month has
 *   finished ([AppSession.cleanedMonth] equals [AppSession.currentMonth]), never on the month change
 *   alone; a rule found gone sets [RuleEditorState.originalGone], and [saveAsNew] keeps the input.
 *
 * Store failures never crash: they set [RuleEditorState.message].
 */
class RuleEditorHolder(
    private val store: CashbackStore,
    private val session: AppSession,
    private val scope: CoroutineScope,
    private val ruleId: RuleId? = null,
    bankName: String? = null,
    month: YearMonth? = null,
) : LeaveGuarded {
    /** The inputs that decide [RuleEditorState.dirty]. */
    private data class Inputs(
        val bank: String,
        val month: YearMonth?,
        val categoryText: String,
        val category: CategoryChoice?,
        val percent: String,
        val upTo: Boolean,
    )

    /** The editor's own state; the bank and month live in their fields. */
    private data class Form(
        val mode: RuleEditorMode,
        val loading: Boolean,
        val category: CategoryPicker,
        val percent: PercentField,
        val upTo: Boolean,
        /** The month the user picked by hand, or the prefilled or preloaded one; null when none. */
        val pickedMonth: YearMonth?,
        val baseline: Inputs,
        val replaces: StoredRule? = null,
        val originalGone: Boolean = false,
        val showErrors: Boolean = false,
        val confirmLeave: Boolean = false,
        val saving: Boolean = false,
        val message: UiMessage? = null,
    )

    private val form = MutableStateFlow(
        Form(
            mode = if (ruleId == null) RuleEditorMode.New else RuleEditorMode.Edit(ruleId),
            loading = ruleId != null,
            category = CategoryPicker.empty(),
            percent = PercentField(),
            upTo = false,
            pickedMonth = month,
            baseline = Inputs(bankName.orEmpty(), month, "", null, "", false),
        ),
    )

    // Declared after [form]: their failure callbacks write to it, and an immediate dispatcher may run
    // them during construction.
    private val bankField = BankField(store, scope, bankName.orEmpty(), onFailure = ::reportFailure)

    private val monthField = MonthField(store, session, scope, month, bankField.text, onFailure = ::reportFailure)

    private val outcome = MutableStateFlow<RuleEditorEvent?>(null)

    /**
     * The outcome of the screen, once there is one. It is set once and kept for the life of the
     * holder, so a collector that starts later (the screen comes back on top after another screen
     * opened over it during the save) still gets it.
     */
    val events: Flow<RuleEditorEvent> = outcome.filterNotNull()

    /** The screen state. */
    val state: StateFlow<RuleEditorState> =
        combine(form, bankField.state, monthField.state, ::stateOf)
            .stateIn(scope, SharingStarted.Eagerly, snapshot())

    /** How many times a re-check after cleanup found the edited rule still there. For tests. */
    internal var originalFoundOnRecheck: Int = 0
        private set

    init {
        if (ruleId != null) {
            scope.launch { preload(ruleId) }
            recheckAfterCleanup(ruleId)
        }
        replacementNotice()
    }

    // Every input intent below is ignored while a save runs: the save writes the values taken when
    // it started and closes the screen on success, so a later change would be silently lost.

    /** The user typed a bank name. */
    fun onBankChange(text: String) = editing { bankField.onTextChange(text) }

    /** The user picked a bank name from the suggestions. */
    fun pickBank(bank: Bank) = editing { bankField.pick(bank) }

    /** The user picked the current or the next month. */
    fun pickMonth(choice: MonthChoice) = editing {
        monthField.pick(choice)
        form.update { it.copy(pickedMonth = monthField.state.value.selected) }
    }

    /** The user typed in the category field. */
    fun onCategoryTextChange(text: String) = editing {
        form.update { it.copy(category = it.category.onTextChange(text)) }
    }

    /** The user picked a dictionary category from the suggestions. */
    fun pickCategory(category: Category) = editing {
        form.update { it.copy(category = it.category.pick(category)) }
    }

    /** The user typed in the percent field. */
    fun onPercentChange(text: String) = editing {
        form.update { it.copy(percent = it.percent.onTextChange(text)) }
    }

    /** The user switched "up to" on or off. */
    fun setUpTo(upTo: Boolean) = editing { form.update { it.copy(upTo = upTo) } }

    /** Runs the input [change] unless a save is running. */
    private inline fun editing(change: () -> Unit) {
        if (!form.value.saving) change()
    }

    /**
     * Saves the rule when [RuleEditorState.canSave]. Otherwise it sets [RuleEditorState.showErrors]
     * and reveals the percent error, so every blocker shows why nothing happened. Ignored while a
     * save runs.
     */
    fun save() {
        if (outcome.value != null || form.value.saving) return
        val current = snapshot()
        if (!current.canSave) {
            if (!current.loading) {
                form.update { it.copy(showErrors = true, percent = it.percent.copy(edited = true)) }
            }
            return
        }
        form.update { it.copy(saving = true) }
        scope.launch {
            val result = try {
                write(current)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form.update { it.copy(saving = false, message = UiMessage.StorageFailure) }
                return@launch
            }
            when (result) {
                is StoreResult.Ok -> {
                    form.update { it.copy(saving = false) }
                    finish(RuleEditorEvent.Saved)
                }
                is StoreResult.Err -> form.update {
                    if (result.error is StoreError.RuleNotFound && it.mode is RuleEditorMode.Edit) {
                        it.copy(saving = false, originalGone = true)
                    } else {
                        it.copy(saving = false, message = result.error.toUiMessage())
                    }
                }
            }
        }
    }

    /** The edited rule is gone: switches to adding a new rule, keeping every input. */
    fun saveAsNew() = editing { form.update { it.copy(mode = RuleEditorMode.New, originalGone = false) } }

    /**
     * Every back path: leaves at once without changes, otherwise asks first. While a save runs it
     * does nothing: the write may already be committing, and its outcome decides the screen.
     */
    override fun requestLeave() {
        if (form.value.saving) return
        if (snapshot().dirty) {
            form.update { it.copy(confirmLeave = true) }
        } else {
            finish(RuleEditorEvent.Leave)
        }
    }

    /** The user agreed to discard the changes. Ignored while a save runs, like [requestLeave]. */
    override fun confirmLeave() {
        if (form.value.saving) return
        form.update { it.copy(confirmLeave = false) }
        finish(RuleEditorEvent.Leave)
    }

    /** The user chose to keep editing; the input stays. */
    override fun cancelLeave() = form.update { it.copy(confirmLeave = false) }

    /** Sets the outcome unless there already is one: the first outcome is final. */
    private fun finish(event: RuleEditorEvent) {
        outcome.compareAndSet(null, event)
    }

    /** The [RuleEditorState.message] has been shown. */
    fun messageShown() = form.update { it.copy(message = null) }

    private suspend fun write(state: RuleEditorState): StoreResult<RuleId> {
        val bank = state.bank.text
        val month = checkNotNull(state.month.selected)
        val category = checkNotNull(state.category.choice)
        val percent = checkNotNull(state.percent.percent)
        val currentMonth = session.currentMonth.value
        return when (val mode = state.mode) {
            RuleEditorMode.New -> store.saveManualRule(bank, month, currentMonth, category, percent, state.upTo)
            is RuleEditorMode.Edit ->
                store.replaceRule(mode.ruleId, bank, month, currentMonth, category, percent, state.upTo)
        }
    }

    private suspend fun preload(id: RuleId) {
        val result = try {
            store.rule(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            form.update { it.copy(loading = false, message = UiMessage.StorageFailure) }
            return
        }
        when (result) {
            is StoreResult.Ok -> {
                val rule = result.value
                // The month first, so the bank change below does not apply the default.
                monthField.preload(rule.month)
                bankField.onTextChange(rule.bank.name)
                val category = CategoryPicker.of(rule.categoryId, rule.displayName)
                val percent = PercentField.of(rule.percent)
                form.update {
                    it.copy(
                        loading = false,
                        category = category,
                        percent = percent,
                        upTo = rule.upTo,
                        pickedMonth = rule.month,
                        baseline = Inputs(rule.bank.name, rule.month, category.text, category.choice, percent.text, rule.upTo),
                    )
                }
            }
            is StoreResult.Err -> form.update {
                it.copy(loading = false, originalGone = true, message = result.error.toUiMessage())
            }
        }
    }

    /**
     * Re-checks the edited rule each time the session finishes the cleanup for a new current month.
     * A cleanup already finished when the editor opens is covered by the preload.
     */
    private fun recheckAfterCleanup(id: RuleId) {
        val cleanedAtStart = session.cleanedMonth.value == session.currentMonth.value
        combine(session.currentMonth, session.cleanedMonth) { current, cleaned -> current.takeIf { it == cleaned } }
            .filterNotNull()
            .distinctUntilChanged()
            .drop(if (cleanedAtStart) 1 else 0)
            .onEach { recheck(id) }
            .launchIn(scope)
    }

    private suspend fun recheck(id: RuleId) {
        val now = form.value
        if (now.mode != RuleEditorMode.Edit(id) || now.originalGone) return
        val result = try {
            store.rule(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportFailure()
            return
        }
        when (result) {
            is StoreResult.Ok -> originalFoundOnRecheck++
            is StoreResult.Err -> form.update { if (it.mode == RuleEditorMode.Edit(id)) it.copy(originalGone = true) else it }
        }
    }

    /** Keeps [RuleEditorState.replaces] up to date with the bank, the month and the category. */
    private fun replacementNotice() {
        combine(bankField.text, monthField.state.map { it.selected }, form.map { it.category.choice }) { bank, month, category ->
            Triple(bank, month, category)
        }
            .distinctUntilChanged()
            .mapLatest { (bank, month, category) -> occupant(bank, month, category) }
            .onEach { occupant -> form.update { it.copy(replaces = occupant) } }
            .launchIn(scope)
    }

    private suspend fun occupant(bank: String, month: YearMonth?, category: CategoryChoice?): StoredRule? {
        if (bank.isBlank() || month == null || category == null) return null
        val rule = try {
            store.ruleAt(bank, month, category)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            reportFailure()
            return null
        }
        return rule?.takeIf { it.id != ruleId }
    }

    private fun snapshot(): RuleEditorState = stateOf(form.value, bankField.state.value, monthField.state.value)

    private fun stateOf(form: Form, bank: BankFieldState, month: MonthFieldState): RuleEditorState {
        val inputs = Inputs(bank.text, form.pickedMonth, form.category.text, form.category.choice, form.percent.text, form.upTo)
        return RuleEditorState(
            mode = form.mode,
            loading = form.loading,
            bank = bank,
            month = month,
            category = form.category,
            percent = form.percent,
            upTo = form.upTo,
            replaces = form.replaces,
            originalGone = form.originalGone,
            showErrors = form.showErrors,
            dirty = !form.loading && inputs != form.baseline,
            confirmLeave = form.confirmLeave,
            saving = form.saving,
            message = form.message,
        )
    }

    private fun reportFailure() {
        form.update { it.copy(message = UiMessage.StorageFailure) }
    }
}
