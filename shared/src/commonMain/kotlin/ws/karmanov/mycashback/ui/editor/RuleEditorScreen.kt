package ws.karmanov.mycashback.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.ui.app.LeaveGuard
import ws.karmanov.mycashback.ui.app.MessageEffect
import ws.karmanov.mycashback.ui.app.ScreenScaffold
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.editor_title_edit
import ws.karmanov.mycashback.ui.resources.editor_title_new

/** The manual rule editor. Every back path goes through [LeaveGuard]. */
@Composable
fun RuleEditorScreen(holder: RuleEditorHolder) {
    val state by holder.state.collectAsState()
    MessageEffect(state.message, holder::messageShown)
    LeaveGuard(holder, state.confirmLeave) { onBack ->
        val title = when (state.mode) {
            RuleEditorMode.New -> stringResource(Res.string.editor_title_new)
            is RuleEditorMode.Edit -> stringResource(Res.string.editor_title_edit)
        }
        ScreenScaffold(title = title, onBack = onBack) { padding ->
            Box(Modifier.fillMaxSize().padding(padding))
        }
    }
}
