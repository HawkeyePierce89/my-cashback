package ws.karmanov.mycashback.ui.importing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.ui.app.LeaveGuard
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.app.monthTitle
import ws.karmanov.mycashback.ui.app.percentText
import ws.karmanov.mycashback.ui.editor.BankInput
import ws.karmanov.mycashback.ui.editor.CategoryInput
import ws.karmanov.mycashback.ui.editor.CategoryPickerSheet
import ws.karmanov.mycashback.ui.editor.EditorTags
import ws.karmanov.mycashback.ui.editor.MonthInput
import ws.karmanov.mycashback.ui.editor.Notice
import ws.karmanov.mycashback.ui.editor.PercentInput
import ws.karmanov.mycashback.ui.editor.UpToSwitch
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.action_cancel
import ws.karmanov.mycashback.ui.resources.action_close
import ws.karmanov.mycashback.ui.resources.action_save
import ws.karmanov.mycashback.ui.resources.ic_add
import ws.karmanov.mycashback.ui.resources.ic_delete
import ws.karmanov.mycashback.ui.resources.import_add_row
import ws.karmanov.mycashback.ui.resources.import_duplicate
import ws.karmanov.mycashback.ui.resources.import_enter_by_hand
import ws.karmanov.mycashback.ui.resources.import_marker_check
import ws.karmanov.mycashback.ui.resources.import_marker_new
import ws.karmanov.mycashback.ui.resources.import_missing
import ws.karmanov.mycashback.ui.resources.import_no_rows_checked
import ws.karmanov.mycashback.ui.resources.import_nothing_title
import ws.karmanov.mycashback.ui.resources.import_recognized
import ws.karmanov.mycashback.ui.resources.import_replace_confirm
import ws.karmanov.mycashback.ui.resources.import_replace_title
import ws.karmanov.mycashback.ui.resources.import_row_remove
import ws.karmanov.mycashback.ui.resources.import_row_save
import ws.karmanov.mycashback.ui.resources.import_title
import ws.karmanov.mycashback.ui.resources.message_nothing_recognised

/** Test tags of the import confirmation. */
object ImportTags {
    /** The checkbox of row [id]. */
    fun check(id: Long): String = "row-check-$id"

    /** The category of row [id]. */
    fun category(id: Long): String = "row-category-$id"

    /** The percent of row [id]. */
    fun percent(id: Long): String = "row-percent-$id"

    /** The duplicate marker of row [id]. */
    fun duplicate(id: Long): String = "row-duplicate-$id"

    /** The "replace the bank's rules" confirm button. */
    const val REPLACE_CONFIRM = "replace-confirm"
}

/**
 * The confirmation of recognised import rows: the bank and the month, the rows with their checks,
 * markers, categories and percents, and the save. Every back path goes through [LeaveGuard].
 */
@Composable
fun ImportConfirmationScreen(holder: ImportConfirmationHolder) {
    val state by holder.state.collectAsState()
    var pickerRow by rememberSaveable { mutableStateOf<Long?>(null) }
    MessageEffect(state.message, holder::messageShown)
    LeaveGuard(holder, state.confirmLeave) { onBack ->
        ScreenScaffold(
            title = stringResource(Res.string.import_title),
            onBack = onBack,
            actions = {
                // In the top bar, so it stays reachable however long the list of rows is. Enabled
                // except while saving: a tap that cannot save reveals every blocker.
                TextButton(
                    onClick = holder::save,
                    enabled = !state.saving,
                    modifier = Modifier.testTag(EditorTags.SAVE),
                ) { Text(stringResource(Res.string.action_save)) }
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.importMissing) {
                    item(key = "missing") { Notice(stringResource(Res.string.import_missing), error = true) }
                }
                item(key = "bank") {
                    BankInput(
                        state.bank,
                        holder::onBankChange,
                        holder::pickBank,
                        Modifier.fillMaxWidth(),
                        enabled = !state.saving,
                        error = state.bankError,
                    )
                }
                item(key = "month") {
                    MonthInput(state.month, holder::pickMonth, enabled = !state.saving, error = state.monthError)
                }
                if (state.noRowCheckedError) {
                    item(key = "no-rows") { Notice(stringResource(Res.string.import_no_rows_checked), error = true) }
                }
                items(state.rows, key = { it.id }) { row ->
                    RowCard(
                        row = row,
                        holder = holder,
                        enabled = !state.saving,
                        categoryError = state.categoryError(row),
                        duplicate = state.duplicates[row.id],
                        onOpenPicker = { pickerRow = row.id },
                    )
                }
                item(key = "add") {
                    TextButton(
                        onClick = { holder.addRow() },
                        enabled = !state.saving,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(painterResource(Res.drawable.ic_add), contentDescription = null)
                        Text(stringResource(Res.string.import_add_row), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
    state.replaceConfirmation?.let { ReplaceDialog(it, holder::confirmReplace, holder::cancelReplace) }
    val editedRow = pickerRow?.let { id -> state.rows.firstOrNull { it.id == id } }
    if (editedRow != null && !state.saving) {
        CategoryPickerSheet(
            picker = editedRow.category,
            onTextChange = { holder.onRowCategoryTextChange(editedRow.id, it) },
            onPick = { holder.pickRowCategory(editedRow.id, it) },
            onDismiss = { pickerRow = null },
        )
    }
}

/** Asks before a save replaces the bank's rules for the month. */
@Composable
private fun ReplaceDialog(confirmation: ReplaceConfirmation, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val month = monthTitle(confirmation.month).replaceFirstChar { it.lowercaseChar() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                pluralStringResource(
                    Res.plurals.import_replace_title,
                    confirmation.count,
                    confirmation.count,
                    confirmation.bankName,
                    month,
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(ImportTags.REPLACE_CONFIRM)) {
                Text(stringResource(Res.string.import_replace_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
}

/**
 * One recognised (or added) row: the check, the category with its marker, the OCR text, the
 * duplicate marker, the percent and "up to".
 */
@Composable
private fun RowCard(
    row: ImportRow,
    holder: ImportConfirmationHolder,
    enabled: Boolean,
    categoryError: Boolean,
    duplicate: DuplicateMarker?,
    onOpenPicker: () -> Unit,
) {
    val name = row.category.displayName ?: row.recognizedName.orEmpty()
    val checkDescription = stringResource(Res.string.import_row_save, name)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = row.checked,
                    onCheckedChange = { holder.toggleRow(row.id) },
                    enabled = enabled,
                    modifier = Modifier
                        .testTag(ImportTags.check(row.id))
                        .semantics { contentDescription = checkDescription },
                )
                CategoryInput(
                    picker = row.category,
                    onClick = onOpenPicker,
                    testTag = ImportTags.category(row.id),
                    modifier = Modifier.weight(1f),
                    marker = markerOf(row.marker),
                    enabled = enabled,
                    error = categoryError,
                )
                IconButton(onClick = { holder.removeRow(row.id) }, enabled = enabled) {
                    Icon(
                        painterResource(Res.drawable.ic_delete),
                        contentDescription = stringResource(Res.string.import_row_remove),
                    )
                }
            }
            val recognized = row.recognizedName
            if (recognized != null && recognized != row.category.displayName) {
                Text(
                    stringResource(Res.string.import_recognized, recognized),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 48.dp),
                )
            }
            if (duplicate != null) {
                Text(
                    stringResource(Res.string.import_duplicate, percentText(duplicate.percent, duplicate.upTo)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 48.dp).testTag(ImportTags.duplicate(row.id)),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.padding(start = 48.dp, end = 8.dp),
            ) {
                PercentInput(
                    field = row.percent,
                    onTextChange = { holder.onRowPercentChange(row.id, it) },
                    testTag = ImportTags.percent(row.id),
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                )
                UpToSwitch(row.upTo, { holder.setRowUpTo(row.id, it) }, Modifier.weight(1f), enabled = enabled)
            }
        }
    }
}

/** The badge for [marker]: "check" for a tolerant match, "new" for a category not in the dictionary. */
private fun markerOf(marker: RowMarker): (@Composable () -> Unit)? = when (marker) {
    RowMarker.NONE -> null
    RowMarker.CHECK -> { { Badge(stringResource(Res.string.import_marker_check), warning = true) } }
    RowMarker.NEW -> { { Badge(stringResource(Res.string.import_marker_new), warning = false) } }
}

@Composable
private fun Badge(text: String, warning: Boolean) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (warning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = if (warning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

/**
 * The screenshots were read but held no cashback category: tells the user so and offers to enter
 * the rules by hand.
 */
@Composable
fun NothingRecognisedDialog(onEnterByHand: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.import_nothing_title)) },
        text = { Text(stringResource(Res.string.message_nothing_recognised)) },
        confirmButton = {
            TextButton(onClick = onEnterByHand) { Text(stringResource(Res.string.import_enter_by_hand)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_close)) }
        },
    )
}
