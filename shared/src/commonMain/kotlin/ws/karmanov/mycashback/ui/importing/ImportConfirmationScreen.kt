package ws.karmanov.mycashback.ui.importing

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.ui.app.LeaveGuard
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.import_title

/** The confirmation of recognised import rows. Every back path goes through [LeaveGuard]. */
@Composable
fun ImportConfirmationScreen(holder: ImportConfirmationHolder) {
    val state by holder.state.collectAsState()
    MessageEffect(state.message, holder::messageShown)
    LeaveGuard(holder, state.confirmLeave) { onBack ->
        ScreenScaffold(title = stringResource(Res.string.import_title), onBack = onBack) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(state.rows, key = { it.id }) { row ->
                    ListItem(
                        leadingContent = {
                            Checkbox(checked = row.checked, onCheckedChange = { holder.toggleRow(row.id) })
                        },
                    ) { Text(row.category.text) }
                }
            }
        }
    }
}
