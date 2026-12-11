package ws.karmanov.mycashback.ui.banks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.app.percentText
import ws.karmanov.mycashback.ui.overview.AddPrefill
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.bank_add_rule
import ws.karmanov.mycashback.ui.resources.bank_rules_empty
import ws.karmanov.mycashback.ui.resources.ic_add

/** One bank and its rules for the shown month. */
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
        floatingActionButton = {
            FloatingActionButton(onClick = { holder.addPrefill()?.let(onAddRule) }) {
                Icon(painterResource(Res.drawable.ic_add), contentDescription = stringResource(Res.string.bank_add_rule))
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (state.loaded && state.rules.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(Res.string.bank_rules_empty), modifier = Modifier.padding(16.dp))
                }
            }
            items(state.rules, key = { it.id.value }) { rule ->
                ListItem(
                    trailingContent = { Text(percentText(rule.percent, rule.upTo)) },
                    modifier = Modifier.clickable { onEditRule(rule.id) },
                ) { Text(rule.displayName) }
            }
        }
    }
}
