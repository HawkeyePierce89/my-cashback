package ws.karmanov.mycashback.ui.banks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoredRule
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.app.messageText
import ws.karmanov.mycashback.ui.app.percentText
import ws.karmanov.mycashback.ui.editor.MonthSegments
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.action_cancel
import ws.karmanov.mycashback.ui.resources.action_delete
import ws.karmanov.mycashback.ui.resources.action_save
import ws.karmanov.mycashback.ui.resources.bank_add_rule
import ws.karmanov.mycashback.ui.resources.bank_delete
import ws.karmanov.mycashback.ui.resources.bank_delete_text
import ws.karmanov.mycashback.ui.resources.bank_delete_title
import ws.karmanov.mycashback.ui.resources.bank_rename
import ws.karmanov.mycashback.ui.resources.bank_rename_title
import ws.karmanov.mycashback.ui.resources.bank_rules_empty
import ws.karmanov.mycashback.ui.resources.ic_add
import ws.karmanov.mycashback.ui.resources.ic_delete
import ws.karmanov.mycashback.ui.resources.ic_edit
import ws.karmanov.mycashback.ui.resources.rule_delete
import ws.karmanov.mycashback.ui.resources.rule_edit

/** Test tags of the bank screen. */
object BankDetailTags {
    const val RENAME_FIELD = "rename-field"
}

/**
 * One bank and its rules for the shown month: edit and delete a rule, add a rule prefilled with the
 * bank and the month, rename the bank and delete it after a confirmation.
 */
@Composable
fun BankDetailScreen(
    holder: BankDetailHolder,
    onBack: () -> Unit,
    onEditRule: (RuleId) -> Unit,
    onAddRule: (AddPrefill) -> Unit,
) {
    val state by holder.state.collectAsState()
    MessageEffect(state.message, holder::messageShown)
    ScreenScaffold(
        title = state.bank?.name.orEmpty(),
        onBack = onBack,
        actions = {
            IconButton(onClick = holder::startRename, enabled = state.bank != null) {
                Icon(painterResource(Res.drawable.ic_edit), contentDescription = stringResource(Res.string.bank_rename))
            }
            IconButton(onClick = holder::requestDeleteBank, enabled = state.bank != null) {
                Icon(painterResource(Res.drawable.ic_delete), contentDescription = stringResource(Res.string.bank_delete))
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { holder.addPrefill()?.let(onAddRule) }) {
                Icon(painterResource(Res.drawable.ic_add), contentDescription = stringResource(Res.string.bank_add_rule))
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.nextMonthAvailable) {
                MonthSegments(
                    current = state.currentMonth,
                    selected = state.monthChoice,
                    onPick = holder::selectMonth,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                if (state.loaded && state.rules.isEmpty()) {
                    item(key = "empty") {
                        Text(stringResource(Res.string.bank_rules_empty), modifier = Modifier.padding(16.dp))
                    }
                }
                items(state.rules, key = { it.id.value }) { rule ->
                    RuleRow(rule, onEdit = { onEditRule(rule.id) }, onDelete = { holder.deleteRule(rule.id) })
                }
            }
        }
    }
    state.rename?.let { rename -> RenameDialog(rename, holder) }
    if (state.confirmDelete) {
        AlertDialog(
            onDismissRequest = holder::cancelDeleteBank,
            title = { Text(stringResource(Res.string.bank_delete_title, state.bank?.name.orEmpty())) },
            text = { Text(stringResource(Res.string.bank_delete_text)) },
            confirmButton = {
                TextButton(onClick = holder::confirmDeleteBank) { Text(stringResource(Res.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = holder::cancelDeleteBank) { Text(stringResource(Res.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun RuleRow(rule: StoredRule, onEdit: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(percentText(rule.percent, rule.upTo))
                IconButton(onClick = onDelete) {
                    Icon(
                        painterResource(Res.drawable.ic_delete),
                        contentDescription = stringResource(Res.string.rule_delete, rule.displayName),
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClickLabel = stringResource(Res.string.rule_edit, rule.displayName), onClick = onEdit),
    ) { Text(rule.displayName) }
}

/** The rename dialog; a failed rename (an empty or taken name) is shown inline under the field. */
@Composable
private fun RenameDialog(rename: RenameDialogState, holder: BankDetailHolder) {
    AlertDialog(
        onDismissRequest = holder::cancelRename,
        title = { Text(stringResource(Res.string.bank_rename)) },
        text = {
            OutlinedTextField(
                value = rename.text,
                onValueChange = holder::onRenameTextChange,
                label = { Text(stringResource(Res.string.bank_rename_title)) },
                singleLine = true,
                isError = rename.error != null,
                supportingText = rename.error?.let { error -> { Text(messageText(error)) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag(BankDetailTags.RENAME_FIELD),
            )
        },
        confirmButton = {
            TextButton(onClick = holder::confirmRename, enabled = !rename.saving) {
                Text(stringResource(Res.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = holder::cancelRename) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
}
