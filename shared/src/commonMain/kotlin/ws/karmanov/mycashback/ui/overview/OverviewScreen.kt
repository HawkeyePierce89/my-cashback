@file:OptIn(ExperimentalLayoutApi::class)

package ws.karmanov.mycashback.ui.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.data.CategoryGroup
import ws.karmanov.mycashback.data.OverviewLine
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.app.monthTitle
import ws.karmanov.mycashback.ui.app.percentText
import ws.karmanov.mycashback.ui.editor.MonthSegments
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.action_cancel
import ws.karmanov.mycashback.ui.resources.add_chooser_import
import ws.karmanov.mycashback.ui.resources.add_chooser_manual
import ws.karmanov.mycashback.ui.resources.add_chooser_title
import ws.karmanov.mycashback.ui.resources.ic_add
import ws.karmanov.mycashback.ui.resources.ic_bank
import ws.karmanov.mycashback.ui.resources.ic_close
import ws.karmanov.mycashback.ui.resources.ic_search
import ws.karmanov.mycashback.ui.resources.nav_banks
import ws.karmanov.mycashback.ui.resources.overview_add
import ws.karmanov.mycashback.ui.resources.overview_empty
import ws.karmanov.mycashback.ui.resources.overview_empty_hint
import ws.karmanov.mycashback.ui.resources.overview_hint
import ws.karmanov.mycashback.ui.resources.overview_hint_add
import ws.karmanov.mycashback.ui.resources.overview_line_description
import ws.karmanov.mycashback.ui.resources.overview_no_results
import ws.karmanov.mycashback.ui.resources.overview_search
import ws.karmanov.mycashback.ui.resources.overview_search_clear

/** Test tags of the overview. */
object OverviewTags {
    const val ADD = "overview-add"
    const val SEARCH = "overview-search"
}

/**
 * The start screen: the month's categories with the banks that pay for them, the month switch, the
 * search, the hint for banks without rules and the empty state.
 *
 * @param onOpenEditor opens the manual editor with a prefill.
 * @param onImport starts an import from screenshots with a prefill for its confirmation; null when
 *   the app has no screenshot source.
 */
@Composable
fun OverviewScreen(
    holder: OverviewHolder,
    onOpenBanks: () -> Unit,
    onOpenBank: (BankId) -> Unit,
    onOpenEditor: (AddPrefill) -> Unit,
    onImport: ((AddPrefill) -> Unit)?,
) {
    val state by holder.state.collectAsState()
    var chooser by remember { mutableStateOf<AddPrefill?>(null) }
    val onAdd = { decision: AddDecision ->
        when (decision) {
            is AddDecision.ManualEditor -> onOpenEditor(decision.prefill)
            is AddDecision.ChooseSource -> chooser = decision.prefill
        }
    }
    MessageEffect(state.message, holder::messageShown)
    ScreenScaffold(
        title = monthTitle(state.month),
        onBack = null,
        actions = {
            IconButton(onClick = onOpenBanks) {
                Icon(painterResource(Res.drawable.ic_bank), contentDescription = stringResource(Res.string.nav_banks))
            }
        },
        floatingActionButton = {
            if (state.firstLoadDone && !state.isEmpty) {
                ExtendedFloatingActionButton(
                    onClick = { onAdd(holder.onAddClicked()) },
                    icon = { Icon(painterResource(Res.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(Res.string.overview_add)) },
                    modifier = Modifier.testTag(OverviewTags.ADD),
                )
            }
        },
    ) { padding ->
        when {
            // Until the bank list and the shown month have both arrived, only the title bar is shown:
            // neither the empty state nor the list may flash on a guess.
            !state.firstLoadDone -> Unit
            state.isEmpty -> EmptyState(padding, onAdd = { onAdd(holder.onAddClicked()) })
            else -> Column(Modifier.fillMaxSize().padding(padding)) {
                if (state.nextMonthAvailable) {
                    MonthSegments(
                        current = state.currentMonth,
                        selected = state.monthChoice,
                        onPick = holder::selectMonth,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                SearchField(state.query, holder::onQueryChange, holder::clearQuery)
                // Until the shown month's overview arrives, the lines of the previous month are not shown.
                if (state.loaded) Groups(state, onOpenBank, onAddForBank = { onAdd(holder.onAddForBank(it)) })
            }
        }
    }
    chooser?.let { prefill ->
        AddChooser(
            onImport = {
                chooser = null
                onImport?.invoke(prefill)
            },
            onManual = {
                chooser = null
                onOpenEditor(prefill)
            },
            onDismiss = { chooser = null },
        )
    }
}

@Composable
private fun EmptyState(padding: PaddingValues, onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(Res.string.overview_empty),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                stringResource(Res.string.overview_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onAdd, modifier = Modifier.testTag(OverviewTags.ADD)) {
                Text(stringResource(Res.string.overview_add))
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onClear: () -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        label = { Text(stringResource(Res.string.overview_search)) },
        leadingIcon = { Icon(painterResource(Res.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(
                        painterResource(Res.drawable.ic_close),
                        contentDescription = stringResource(Res.string.overview_search_clear),
                    )
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(OverviewTags.SEARCH),
    )
}

@Composable
private fun Groups(state: OverviewState, onOpenBank: (BankId) -> Unit, onAddForBank: (Bank) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // Room for the floating "add" button under the last line.
        contentPadding = PaddingValues(bottom = 88.dp),
    ) {
        if (state.banksWithoutRules.isNotEmpty()) {
            item(key = "hint") { Hint(state.banksWithoutRules, onAddForBank) }
        }
        if (state.noResults) {
            item(key = "no-results") {
                Text(
                    stringResource(Res.string.overview_no_results),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
        for (group in state.groups) {
            val key = group.key()
            if (group.lines.size == 1) {
                item(key = "single:$key") {
                    LineRow(group, group.lines.single(), single = true, onOpenBank)
                    HorizontalDivider()
                }
            } else {
                item(key = "header:$key") {
                    Text(
                        group.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (group.baseRate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(group.lines, key = { "line:${it.ruleId.value}" }) { line ->
                    LineRow(group, line, single = false, onOpenBank)
                }
                item(key = "divider:$key") { HorizontalDivider() }
            }
        }
    }
}

/** The stable list key of a group: its dictionary category, or its title for a new category. */
private fun CategoryGroup.key(): String = categoryId ?: "title:$title"

/**
 * One bank's offer in a group, read by screen readers as one sentence: category, bank, percent. A
 * [single] line carries the category title on the same row.
 */
@Composable
private fun LineRow(group: CategoryGroup, line: OverviewLine, single: Boolean, onOpenBank: (BankId) -> Unit) {
    val percent = percentText(line.percent, line.upTo)
    val description = stringResource(Res.string.overview_line_description, group.title, line.bank.name, percent)
    val emphasised = line.best && !single
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onOpenBank(line.bank.id) }
            .clearAndSetSemantics { contentDescription = description }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (single) {
            Column(Modifier.weight(1f)) {
                Text(
                    group.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (group.baseRate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                Text(line.bank.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text(line.bank.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 8.dp))
        }
        Text(
            percent,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (emphasised) FontWeight.Bold else null,
            color = if (emphasised) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** "No categories for this month: …", each bank a chip that opens the add flow for it. */
@Composable
private fun Hint(banks: List<Bank>, onAddForBank: (Bank) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(stringResource(Res.string.overview_hint), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (bank in banks) {
                    val description = stringResource(Res.string.overview_hint_add, bank.name)
                    AssistChip(
                        onClick = { onAddForBank(bank) },
                        label = { Text(bank.name) },
                        modifier = Modifier.semantics { contentDescription = description },
                    )
                }
            }
        }
    }
}

/** With a screenshot source, "add" asks whether to import screenshots or to enter a rule by hand. */
@Composable
private fun AddChooser(onImport: () -> Unit, onManual: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.add_chooser_title)) },
        text = {
            Column {
                TextButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.add_chooser_import))
                }
                TextButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.add_chooser_manual))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
}
