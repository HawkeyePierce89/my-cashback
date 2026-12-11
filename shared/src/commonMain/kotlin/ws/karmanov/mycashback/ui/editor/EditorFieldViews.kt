@file:OptIn(ExperimentalMaterial3Api::class)

package ws.karmanov.mycashback.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plusMonth
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.ui.app.monthTitle
import ws.karmanov.mycashback.ui.overview.MonthChoice
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.field_bank
import ws.karmanov.mycashback.ui.resources.field_bank_empty
import ws.karmanov.mycashback.ui.resources.field_category
import ws.karmanov.mycashback.ui.resources.field_category_missing
import ws.karmanov.mycashback.ui.resources.field_category_placeholder
import ws.karmanov.mycashback.ui.resources.field_month
import ws.karmanov.mycashback.ui.resources.field_month_expired
import ws.karmanov.mycashback.ui.resources.field_month_missing
import ws.karmanov.mycashback.ui.resources.field_percent
import ws.karmanov.mycashback.ui.resources.field_percent_empty
import ws.karmanov.mycashback.ui.resources.field_percent_malformed
import ws.karmanov.mycashback.ui.resources.field_percent_out_of_range
import ws.karmanov.mycashback.ui.resources.field_up_to

/** Test tags of the editor fields, shared by the rule editor and the import confirmation. */
object EditorTags {
    const val BANK = "bank-field"
    const val CATEGORY = "category-field"
    const val PERCENT = "percent-field"
    const val SAVE = "save"
}

/**
 * The bank name with the known banks as suggestion chips under it while the field has focus. A
 * name no bank has yet is allowed. [error] shows "enter the bank name" under the field.
 */
@Composable
fun BankInput(
    state: BankFieldState,
    onTextChange: (String) -> Unit,
    onPick: (Bank) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        OutlinedTextField(
            value = state.text,
            onValueChange = onTextChange,
            label = { Text(stringResource(Res.string.field_bank)) },
            enabled = enabled,
            singleLine = true,
            isError = error,
            supportingText = if (error) {
                { Text(stringResource(Res.string.field_bank_empty)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(EditorTags.BANK).onFocusChanged { focused = it.isFocused },
        )
        val suggestions = state.suggestions.filter { it.name != state.text }
        if (enabled && focused && suggestions.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                items(suggestions, key = { it.id.value }) { bank ->
                    SuggestionChip(onClick = { onPick(bank) }, label = { Text(bank.name) })
                }
            }
        }
    }
}

/**
 * The month as two segments, the current month and the next, with the expired-month notice. [error]
 * shows "pick a month" under them.
 */
@Composable
fun MonthInput(
    state: MonthFieldState,
    onPick: (MonthChoice) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    error: Boolean = false,
) {
    Column(modifier) {
        Text(
            stringResource(Res.string.field_month),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        MonthSegments(
            current = state.current,
            selected = state.selectedChoice,
            onPick = onPick,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
        )
        if (state.monthExpired) {
            FieldError(stringResource(Res.string.field_month_expired))
        } else if (error) {
            FieldError(stringResource(Res.string.field_month_missing))
        }
    }
}

/** An inline error under a field that has no supporting text of its own. */
@Composable
private fun FieldError(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/**
 * The two-segment switch between [current] and the month after it, used by the editor, the
 * confirmation, the overview and the bank screen. [selected] null leaves both segments off.
 */
@Composable
fun MonthSegments(
    current: YearMonth,
    selected: MonthChoice?,
    onPick: (MonthChoice) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val months = listOf(MonthChoice.CURRENT to current, MonthChoice.NEXT to current.plusMonth())
    SingleChoiceSegmentedButtonRow(modifier) {
        months.forEachIndexed { index, (choice, month) ->
            SegmentedButton(
                selected = selected == choice,
                onClick = { onPick(choice) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, months.size),
            ) { Text(monthTitle(month)) }
        }
    }
}

/**
 * The picked category as a button that opens the [CategoryPickerSheet], with an optional [marker]
 * (the import confirmation's "check" and "new"). [error] outlines it in the error colour and shows
 * "pick a category" under it.
 */
@Composable
fun CategoryInput(
    picker: CategoryPicker,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = EditorTags.CATEGORY,
    marker: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    error: Boolean = false,
) {
    Column(modifier) {
        CategoryButton(picker, onClick, testTag, marker, enabled, error)
        if (error) FieldError(stringResource(Res.string.field_category_missing))
    }
}

@Composable
private fun CategoryButton(
    picker: CategoryPicker,
    onClick: () -> Unit,
    testTag: String,
    marker: @Composable (() -> Unit)?,
    enabled: Boolean,
    error: Boolean,
) {
    val label = stringResource(Res.string.field_category)
    val name = picker.displayName
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        border = BorderStroke(1.dp, if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(testTag)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { },
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    name ?: stringResource(Res.string.field_category_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (marker != null) {
                Spacer(Modifier.padding(start = 8.dp))
                marker()
            }
        }
    }
}

/** The percent with an inline error once the user has edited it. A comma and a dot are both accepted. */
@Composable
fun PercentInput(
    field: PercentField,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = EditorTags.PERCENT,
    enabled: Boolean = true,
) {
    val error = field.shownError
    OutlinedTextField(
        value = field.text,
        onValueChange = onTextChange,
        label = { Text(stringResource(Res.string.field_percent)) },
        enabled = enabled,
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(percentErrorText(it)) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        modifier = modifier.testTag(testTag),
    )
}

@Composable
private fun percentErrorText(error: PercentError): String = stringResource(
    when (error) {
        PercentError.EMPTY -> Res.string.field_percent_empty
        PercentError.MALFORMED -> Res.string.field_percent_malformed
        PercentError.OUT_OF_RANGE -> Res.string.field_percent_out_of_range
    },
)

/** The "up to" switch: the whole row is one toggle for touch and screen readers. */
@Composable
fun UpToSwitch(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(Res.string.field_up_to), modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
