package ws.karmanov.mycashback.ui.banks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.banks_empty
import ws.karmanov.mycashback.ui.resources.banks_title

/** The banks list, the most recently used first. */
@Composable
fun BanksScreen(holder: BanksHolder, onBack: () -> Unit, onOpenBank: (BankId) -> Unit) {
    val state by holder.state.collectAsState()
    MessageEffect(state.message, holder::messageShown)
    ScreenScaffold(title = stringResource(Res.string.banks_title), onBack = onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (state.loaded && state.banks.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(Res.string.banks_empty), modifier = Modifier.padding(16.dp))
                }
            }
            items(state.banks, key = { it.id.value }) { bank ->
                ListItem(
                    modifier = Modifier.clickable { onOpenBank(bank.id) },
                ) { Text(bank.name) }
            }
        }
    }
}
