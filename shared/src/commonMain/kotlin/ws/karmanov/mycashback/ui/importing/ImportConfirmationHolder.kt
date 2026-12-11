package ws.karmanov.mycashback.ui.importing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.core.category.Category
import ws.karmanov.mycashback.core.category.MatchKind
import ws.karmanov.mycashback.core.importing.ImportedEntry
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.CashbackStore
import ws.karmanov.mycashback.data.CategoryChoice
import ws.karmanov.mycashback.data.ConfirmedEntry
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.data.StoreResult
import ws.karmanov.mycashback.data.importDuplicates
import ws.karmanov.mycashback.ui.app.AppSession
import ws.karmanov.mycashback.ui.app.LeaveGuarded
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.toUiMessage
import ws.karmanov.mycashback.ui.editor.BankField
import ws.karmanov.mycashback.ui.editor.BankFieldState
import ws.karmanov.mycashback.ui.editor.CategoryPicker
import ws.karmanov.mycashback.ui.editor.MonthField
import ws.karmanov.mycashback.ui.editor.MonthFieldState
import ws.karmanov.mycashback.ui.editor.PercentField
import ws.karmanov.mycashback.ui.overview.MonthChoice

/**
 * The entry as recognised, ready to save: a [CategoryChoice.Known] id for a dictionary category,
 * otherwise [CategoryChoice.FreeText] of the display name; the OCR text is kept as provenance.
 */
fun ImportedEntry.toConfirmedEntry(): ConfirmedEntry = ConfirmedEntry(
    category = categoryId?.let(CategoryChoice::Known) ?: CategoryChoice.FreeText(displayName),
    recognizedName = recognizedName,
    percent = percent,
    upTo = upTo,
)

/** What a confirmation row is marked with. */
enum class RowMarker {
    /** Nothing to point out. */
    NONE,

    /** The name was matched to a dictionary category tolerantly (a misread name): worth a check. */
    CHECK,

    /** The name is not a dictionary category; a new category will be created. */
    NEW,
}

/**
 * One row of the import confirmation.
 *
 * @property id stable for the life of the screen, also across edits; never reused.
 * @property recognizedName the text OCR read, kept apart from the editable category; null for a row
 *   added by hand.
 * @property checked only checked rows are saved.
 * @property importedMatch how the recognised name matched the dictionary; null for a row added by
 *   hand.
 * @property categoryEdited the user changed the category, so [importedMatch] no longer applies.
 */
data class ImportRow(
    val id: Long,
    val recognizedName: String?,
    val category: CategoryPicker,
    val percent: PercentField,
    val upTo: Boolean,
    val checked: Boolean,
    val importedMatch: MatchKind? = null,
    val categoryEdited: Boolean = false,
) {
    /** The marker shown next to the row. */
    val marker: RowMarker
        get() = when {
            category.offersNew -> RowMarker.NEW
            category.match == MatchKind.TOLERANT -> RowMarker.CHECK
            !categoryEdited && importedMatch == MatchKind.TOLERANT -> RowMarker.CHECK
            else -> RowMarker.NONE
        }

    /** The category and the percent can be saved. */
    val isValid: Boolean get() = category.choice != null && percent.percent != null

    /** What a save passes to the store, or null when the row is not valid. */
    fun toConfirmedEntry(): ConfirmedEntry? {
        val choice = category.choice ?: return null
        val percent = percent.percent ?: return null
        return ConfirmedEntry(choice, recognizedName, percent, upTo)
    }
}

/**
 * A checked row that a save drops as a duplicate: another checked row has the same category
 * identity and wins (the higher percent, the first row on a tie; see [importDuplicates]).
 *
 * @property keptRowId the row saved in its place.
 * @property percent the kept row's percent.
 * @property upTo the kept row's "up to".
 */
data class DuplicateMarker(val keptRowId: Long, val percent: Percent, val upTo: Boolean)

/**
 * The question asked before a save that replaces rules: the bank [bankName] already has [count]
 * rules for [month], and the save replaces them all.
 */
data class ReplaceConfirmation(val bankName: String, val month: YearMonth, val count: Int)

/** One-off signals from the import confirmation to its screen. */
sealed interface ImportConfirmationEvent {
    /** The import was saved for [month]; the app returns to the overview of that month. */
    data class Saved(val month: YearMonth) : ImportConfirmationEvent

    /** The user may leave: nothing was changed, or the user agreed to discard the changes. */
    data object Leave : ImportConfirmationEvent
}

/**
 * What the import confirmation shows.
 *
 * @property importMissing the recognised entries are no longer available (the app was restarted);
 *   nothing can be saved.
 * @property duplicates the checked rows a save drops as duplicates, by row id.
 * @property replaceConfirmation a save found rules to replace and asks first; null when not asking.
 * @property showErrors a save was tapped while something blocked it, so every blocker is shown inline.
 * @property dirty some input differs from the recognised import.
 * @property confirmLeave the user asked to leave with changes; the discard dialog is shown.
 * @property saving a save is running.
 * @property message something to tell the user, until [ImportConfirmationHolder.messageShown].
 */
data class ImportConfirmationState(
    val bank: BankFieldState,
    val month: MonthFieldState,
    val rows: List<ImportRow>,
    val importMissing: Boolean = false,
    val duplicates: Map<Long, DuplicateMarker> = emptyMap(),
    val replaceConfirmation: ReplaceConfirmation? = null,
    val showErrors: Boolean = false,
    val dirty: Boolean = false,
    val confirmLeave: Boolean = false,
    val saving: Boolean = false,
    val message: UiMessage? = null,
) {
    /** The rows a save stores. */
    val checkedRows: List<ImportRow> get() = rows.filter { it.checked }

    /** Some row is checked, every checked row is valid, and nothing else blocks a save. */
    val canSave: Boolean
        get() = !saving && !importMissing && !bank.isBlank && month.selected != null &&
            checkedRows.isNotEmpty() && checkedRows.all { it.isValid }

    /** The blank bank name is shown as an error. */
    val bankError: Boolean get() = showErrors && bank.isBlank

    /** The missing month is shown as an error; an expired month keeps its own message instead. */
    val monthError: Boolean get() = showErrors && month.selected == null && !month.monthExpired

    /** "Check at least one row" is shown. */
    val noRowCheckedError: Boolean get() = showErrors && checkedRows.isEmpty()

    /** The missing category of [row] is shown as an error under its category button. */
    fun categoryError(row: ImportRow): Boolean = showErrors && row.checked && row.category.choice == null
}

/**
 * The state and intents of the import confirmation, for the entries kept in [pendingImports] under
 * [importId].
 *
 * - Each recognised entry becomes a row, checked when the entry was selected on the screenshot. Rows
 *   can be toggled, edited through the same category picker and percent field as the rule editor,
 *   removed, and added by hand.
 * - The bank and the month use the rule editor's fields, optionally prefilled with [bankName] and
 *   [month] (the overview hint's bank; a prefilled month counts as picked by hand).
 * - The save button is never disabled except while a save runs. A save that something blocks sets
 *   [ImportConfirmationState.showErrors], which reveals every blocker inline.
 * - A save first counts the bank's rules for the month ([CashbackStore.ruleCount], fresh at save
 *   time). When there are some, it asks through [ImportConfirmationState.replaceConfirmation] and
 *   writes only after [confirmReplace]; [cancelReplace] keeps the input.
 * - A save stores only the checked rows through [CashbackStore.saveImport], emits
 *   [ImportConfirmationEvent.Saved] with the month, and forgets the pending import. Checked rows the
 *   store drops as duplicates are marked in [ImportConfirmationState.duplicates].
 * - Every back path calls [requestLeave]; [ImportConfirmationEvent.Leave] is emitted only when
 *   nothing was changed or after [confirmLeave].
 * - When the current month moves, an expired month is cleared and must be picked again (see
 *   [MonthField]); the rows are kept.
 *
 * Store failures never crash: they set [ImportConfirmationState.message].
 */
class ImportConfirmationHolder(
    private val store: CashbackStore,
    private val session: AppSession,
    private val scope: CoroutineScope,
    private val pendingImports: PendingImports,
    private val importId: Long,
    bankName: String? = null,
    month: YearMonth? = null,
) : LeaveGuarded {
    /** The inputs of one row that decide [ImportConfirmationState.dirty]. */
    private data class RowInputs(
        val id: Long,
        val categoryText: String,
        val category: CategoryChoice?,
        val percent: String,
        val upTo: Boolean,
        val checked: Boolean,
    )

    /** The inputs that decide [ImportConfirmationState.dirty]. */
    private data class Inputs(val bank: String, val month: YearMonth?, val rows: List<RowInputs>)

    /** The holder's own state; the bank and month live in their fields. */
    private data class Form(
        val rows: List<ImportRow>,
        val importMissing: Boolean,
        /** The month the user picked by hand; null when none. */
        val pickedMonth: YearMonth?,
        val baseline: Inputs,
        val replaceConfirmation: ReplaceConfirmation? = null,
        val showErrors: Boolean = false,
        val confirmLeave: Boolean = false,
        val saving: Boolean = false,
        val message: UiMessage? = null,
    )

    private var nextRowId = 0L

    private val form: MutableStateFlow<Form> = run {
        val entries = pendingImports[importId]
        val rows = entries.orEmpty().map(::rowOf)
        MutableStateFlow(
            Form(
                rows = rows,
                importMissing = entries == null,
                pickedMonth = month,
                baseline = Inputs(bankName.orEmpty(), month, rows.map { it.inputs() }),
            ),
        )
    }

    // Declared after [form]: their failure callbacks write to it, and an immediate dispatcher may run
    // them during construction.
    private val bankField = BankField(store, scope, bankName.orEmpty(), onFailure = ::reportFailure)

    private val monthField = MonthField(store, session, scope, month, bankField.text, onFailure = ::reportFailure)

    private val outcome = MutableStateFlow<ImportConfirmationEvent?>(null)

    /**
     * The outcome of the screen, once there is one. It is set once and kept for the life of the
     * holder, so a collector that starts later (the screen comes back on top after another screen
     * opened over it during the save) still gets it.
     */
    val events: Flow<ImportConfirmationEvent> = outcome.filterNotNull()

    /** The screen state. */
    val state: StateFlow<ImportConfirmationState> =
        combine(form, bankField.state, monthField.state, ::stateOf)
            .stateIn(scope, SharingStarted.Eagerly, snapshot())

    // Every input intent below is ignored while a save runs: the save writes the rows taken when it
    // started and closes the screen on success, so a later change would be silently lost.

    /** The user typed a bank name. */
    fun onBankChange(text: String) = editing { bankField.onTextChange(text) }

    /** The user picked a bank name from the suggestions. */
    fun pickBank(bank: Bank) = editing { bankField.pick(bank) }

    /** The user picked the current or the next month. */
    fun pickMonth(choice: MonthChoice) = editing {
        monthField.pick(choice)
        form.update { it.copy(pickedMonth = monthField.state.value.selected) }
    }

    /** The user checked or unchecked row [rowId]. */
    fun toggleRow(rowId: Long) = updateRow(rowId) { it.copy(checked = !it.checked) }

    /** The user typed in the category field of row [rowId]. */
    fun onRowCategoryTextChange(rowId: Long, text: String) =
        updateRow(rowId) { it.copy(category = it.category.onTextChange(text), categoryEdited = true) }

    /** The user picked a dictionary category for row [rowId]. */
    fun pickRowCategory(rowId: Long, category: Category) =
        updateRow(rowId) { it.copy(category = it.category.pick(category), categoryEdited = true) }

    /** The user typed in the percent field of row [rowId]. */
    fun onRowPercentChange(rowId: Long, text: String) =
        updateRow(rowId) { it.copy(percent = it.percent.onTextChange(text)) }

    /** The user switched "up to" of row [rowId] on or off. */
    fun setRowUpTo(rowId: Long, upTo: Boolean) = updateRow(rowId) { it.copy(upTo = upTo) }

    /** The user removed row [rowId]. */
    fun removeRow(rowId: Long) = editing { form.update { f -> f.copy(rows = f.rows.filterNot { it.id == rowId }) } }

    /**
     * Adds an empty, checked row with no recognised name at the end, and returns its id; null, with
     * no row added, while a save runs.
     */
    fun addRow(): Long? {
        if (form.value.saving) return null
        val row = ImportRow(
            id = nextRowId++,
            recognizedName = null,
            category = CategoryPicker.empty(),
            percent = PercentField(),
            upTo = false,
            checked = true,
        )
        form.update { it.copy(rows = it.rows + row) }
        return row.id
    }

    /**
     * Saves the checked rows when [ImportConfirmationState.canSave]; otherwise it sets
     * [ImportConfirmationState.showErrors] and reveals the percent errors of the checked rows, so
     * every blocker shows why nothing happened. When the bank already has rules for the month (counted
     * now), it asks through [ImportConfirmationState.replaceConfirmation] instead of writing.
     */
    fun save() {
        if (outcome.value != null || form.value.saving || form.value.replaceConfirmation != null) return
        val current = snapshot()
        if (!current.canSave) {
            form.update { f ->
                f.copy(
                    showErrors = true,
                    rows = f.rows.map { if (it.checked) it.copy(percent = it.percent.copy(edited = true)) else it },
                )
            }
            return
        }
        val bank = current.bank.text
        val month = checkNotNull(current.month.selected)
        form.update { it.copy(saving = true) }
        scope.launch {
            val count = try {
                store.ruleCount(bank, month)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form.update { it.copy(saving = false, message = UiMessage.StorageFailure) }
                return@launch
            }
            if (count > 0) {
                form.update { it.copy(saving = false, replaceConfirmation = ReplaceConfirmation(bank.trim(), month, count)) }
            } else {
                write(bank, month, current.checkedRows)
            }
        }
    }

    /**
     * The user agreed to replace the bank's rules: saves. When the bank or the month changed since
     * the question was asked, or the input can no longer be saved, it asks again through [save]
     * instead.
     */
    fun confirmReplace() {
        val confirmation = form.value.replaceConfirmation ?: return
        if (outcome.value != null || form.value.saving) return
        form.update { it.copy(replaceConfirmation = null) }
        val current = snapshot()
        val month = current.month.selected
        if (!current.canSave || current.bank.text.trim() != confirmation.bankName || month != confirmation.month) {
            save()
            return
        }
        form.update { it.copy(saving = true) }
        scope.launch { write(current.bank.text, checkNotNull(month), current.checkedRows) }
    }

    /** The user declined to replace the bank's rules; nothing is written and the input stays. */
    fun cancelReplace() = form.update { it.copy(replaceConfirmation = null) }

    /** Writes the [checked] rows; [ImportConfirmationState.saving] is already set. */
    private suspend fun write(bank: String, month: YearMonth, checked: List<ImportRow>) {
        val entries = checked.map { checkNotNull(it.toConfirmedEntry()) }
        val result = try {
            store.saveImport(bank, month, session.currentMonth.value, entries)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            form.update { it.copy(saving = false, message = UiMessage.StorageFailure) }
            return
        }
        when (result) {
            is StoreResult.Ok -> {
                form.update { it.copy(saving = false) }
                pendingImports.remove(importId)
                finish(ImportConfirmationEvent.Saved(month))
            }
            is StoreResult.Err -> form.update { f ->
                f.copy(saving = false, message = saveFailureMessage(result.error, f.rows, checked))
            }
        }
    }

    /**
     * Every back path: leaves at once without changes, otherwise asks first. While a save runs it
     * does nothing: the write may already be committing, and its outcome decides the screen.
     */
    override fun requestLeave() {
        if (form.value.saving) return
        if (snapshot().dirty) {
            form.update { it.copy(confirmLeave = true) }
        } else {
            leave()
        }
    }

    /** The user agreed to discard the changes. Ignored while a save runs, like [requestLeave]. */
    override fun confirmLeave() {
        if (form.value.saving) return
        form.update { it.copy(confirmLeave = false) }
        leave()
    }

    /** The user chose to keep editing; the input stays. */
    override fun cancelLeave() = form.update { it.copy(confirmLeave = false) }

    /** The [ImportConfirmationState.message] has been shown. */
    fun messageShown() = form.update { it.copy(message = null) }

    private fun leave() {
        if (outcome.value != null) return
        pendingImports.remove(importId)
        finish(ImportConfirmationEvent.Leave)
    }

    /** Sets the outcome unless there already is one: the first outcome is final. */
    private fun finish(event: ImportConfirmationEvent) {
        outcome.compareAndSet(null, event)
    }

    private fun rowOf(entry: ImportedEntry): ImportRow = ImportRow(
        id = nextRowId++,
        recognizedName = entry.recognizedName,
        category = CategoryPicker.of(entry.categoryId, entry.displayName),
        percent = PercentField.of(entry.percent),
        upTo = entry.upTo,
        checked = entry.selected,
        importedMatch = entry.match,
    )

    private fun updateRow(rowId: Long, change: (ImportRow) -> ImportRow) = editing {
        form.update { f -> f.copy(rows = f.rows.map { if (it.id == rowId) change(it) else it }) }
    }

    /** Runs the input [change] unless a save is running. */
    private inline fun editing(change: () -> Unit) {
        if (!form.value.saving) change()
    }

    private fun snapshot(): ImportConfirmationState = stateOf(form.value, bankField.state.value, monthField.state.value)

    private fun stateOf(form: Form, bank: BankFieldState, month: MonthFieldState): ImportConfirmationState {
        val inputs = Inputs(bank.text, form.pickedMonth, form.rows.map { it.inputs() })
        return ImportConfirmationState(
            bank = bank,
            month = month,
            rows = form.rows,
            importMissing = form.importMissing,
            duplicates = duplicatesOf(form.rows),
            replaceConfirmation = form.replaceConfirmation,
            showErrors = form.showErrors,
            dirty = inputs != form.baseline,
            confirmLeave = form.confirmLeave,
            saving = form.saving,
            message = form.message,
        )
    }

    private fun ImportRow.inputs() = RowInputs(id, category.text, category.choice, percent.text, upTo, checked)

    private fun reportFailure() {
        form.update { it.copy(message = UiMessage.StorageFailure) }
    }
}

/** The checked [rows] a save drops as duplicates, by row id, each with the row kept in its place. */
internal fun duplicatesOf(rows: List<ImportRow>): Map<Long, DuplicateMarker> {
    val checked = rows.filter { it.checked }
    val entries = checked.map { it.toConfirmedEntry() }
    return importDuplicates(entries).entries.associate { (dropped, kept) ->
        val entry = checkNotNull(entries[kept])
        checked[dropped].id to DuplicateMarker(checked[kept].id, entry.percent, entry.upTo)
    }
}

/**
 * The message for a failed save of the [checked] rows. The store numbers an invalid entry among the
 * saved (checked) rows; the user sees it numbered among all [rows].
 */
internal fun saveFailureMessage(error: StoreError, rows: List<ImportRow>, checked: List<ImportRow>): UiMessage {
    if (error is StoreError.InvalidEntry) {
        val row = checked.getOrNull(error.index)
        val position = rows.indexOfFirst { it.id == row?.id }
        if (position >= 0) return UiMessage.InvalidEntry(position)
    }
    return error.toUiMessage()
}
