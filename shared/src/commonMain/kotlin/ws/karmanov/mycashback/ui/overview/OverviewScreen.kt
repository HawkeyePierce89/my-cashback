package ws.karmanov.mycashback.ui.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.app.monthTitle
import ws.karmanov.mycashback.ui.app.percentText
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.ic_bank
import ws.karmanov.mycashback.ui.resources.nav_banks
import ws.karmanov.mycashback.ui.resources.overview_empty

/** The start screen: the month's categories with the banks that pay for them. */
@Composable
fun OverviewScreen(
    holder: OverviewHolder,
    onOpenBanks: () -> Unit,
    onOpenBank: (BankId) -> Unit,
) {
    val state by holder.state.collectAsState()
    MessageEffect(state.message, holder::messageShown)
    ScreenScaffold(
        title = monthTitle(state.month),
        onBack = null,
        actions = {
            IconButton(onClick = onOpenBanks) {
                Icon(painterResource(Res.drawable.ic_bank), contentDescription = stringResource(Res.string.nav_banks))
            }
        },
    ) { padding ->
        if (state.isEmpty) {
            Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(Res.string.overview_empty), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(state.groups, key = { it.categoryId ?: it.title }) { group ->
                    Text(
                        group.title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    for (line in group.lines) {
                        ListItem(
                            trailingContent = { Text(percentText(line.percent, line.upTo)) },
                            modifier = Modifier.clickable { onOpenBank(line.bank.id) },
                        ) { Text(line.bank.name) }
                    }
                }
            }
        }
    }
}
