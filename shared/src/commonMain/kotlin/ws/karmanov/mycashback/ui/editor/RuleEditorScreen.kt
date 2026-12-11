package ws.karmanov.mycashback.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.ui.app.LeaveGuard
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.app.percentText
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.action_save
import ws.karmanov.mycashback.ui.resources.editor_original_gone
import ws.karmanov.mycashback.ui.resources.editor_replaces
import ws.karmanov.mycashback.ui.resources.editor_save_as_new
import ws.karmanov.mycashback.ui.resources.editor_title_edit
import ws.karmanov.mycashback.ui.resources.editor_title_new

/**
 * The manual rule editor: the bank, the month, the category, the percent and "up to", with the
 * replacement and "rule was deleted" notices. Every back path goes through [LeaveGuard].
 */
@Composable
fun RuleEditorScreen(holder: RuleEditorHolder) {
    val state by holder.state.collectAsState()
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    MessageEffect(state.message, holder::messageShown)
    LeaveGuard(holder, state.confirmLeave) { onBack ->
        val title = when (state.mode) {
            RuleEditorMode.New -> stringResource(Res.string.editor_title_new)
            is RuleEditorMode.Edit -> stringResource(Res.string.editor_title_edit)
        }
        ScreenScaffold(title = title, onBack = onBack) { padding ->
            if (state.loading) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                EditorFields(state, holder, padding, onOpenPicker = { pickerOpen = true })
            }
        }
    }
    if (pickerOpen && !state.saving) {
        CategoryPickerSheet(
            picker = state.category,
            onTextChange = holder::onCategoryTextChange,
            onPick = holder::pickCategory,
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun EditorFields(
    state: RuleEditorState,
    holder: RuleEditorHolder,
    padding: PaddingValues,
    onOpenPicker: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (state.originalGone) {
            Notice(stringResource(Res.string.editor_original_gone), error = true) {
                TextButton(onClick = holder::saveAsNew) { Text(stringResource(Res.string.editor_save_as_new)) }
            }
        }
        // While a save runs the inputs are locked: the save writes the values taken when it started.
        val editable = !state.saving
        BankInput(
            state.bank,
            holder::onBankChange,
            holder::pickBank,
            Modifier.fillMaxWidth(),
            enabled = editable,
            error = state.bankError,
        )
        MonthInput(state.month, holder::pickMonth, enabled = editable, error = state.monthError)
        CategoryInput(state.category, onClick = onOpenPicker, enabled = editable, error = state.categoryError)
        PercentInput(state.percent, holder::onPercentChange, Modifier.fillMaxWidth(), enabled = editable)
        UpToSwitch(state.upTo, holder::setUpTo, Modifier.fillMaxWidth(), enabled = editable)
        state.replaces?.let { other ->
            Notice(
                stringResource(Res.string.editor_replaces, other.displayName, percentText(other.percent, other.upTo)),
                error = false,
            )
        }
        // Enabled except while saving: a tap on a form that cannot be saved reveals every blocker.
        Button(
            onClick = holder::save,
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth().testTag(EditorTags.SAVE),
        ) { Text(stringResource(Res.string.action_save)) }
    }
}

/** A notice card above or below the fields, with an optional action. */
@Composable
internal fun Notice(text: String, error: Boolean, action: @Composable (() -> Unit)? = null) {
    val colors = if (error) {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
    } else {
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
    Card(colors = colors, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (action != null) action()
        }
    }
}
