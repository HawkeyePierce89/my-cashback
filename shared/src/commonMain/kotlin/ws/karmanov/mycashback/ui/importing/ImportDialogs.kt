package ws.karmanov.mycashback.ui.importing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.action_cancel
import ws.karmanov.mycashback.ui.resources.action_close
import ws.karmanov.mycashback.ui.resources.import_enter_by_hand
import ws.karmanov.mycashback.ui.resources.import_nothing_title
import ws.karmanov.mycashback.ui.resources.import_pick_again
import ws.karmanov.mycashback.ui.resources.import_progress
import ws.karmanov.mycashback.ui.resources.import_too_many
import ws.karmanov.mycashback.ui.resources.message_nothing_recognised

/** Test tags of the import dialogs. */
object ImportDialogTags {
    /** The recognition progress dialog. */
    const val PROGRESS = "import-progress"

    /** The cancel button of the progress dialog. */
    const val PROGRESS_CANCEL = "import-progress-cancel"
}

/**
 * The dialogs of the running [ImportSession], shown at the navigation root over whatever screen is on
 * top: the recognition progress and the too-many question. Nothing for the other states.
 */
@Composable
fun ImportSessionDialogs(state: ImportState, session: ImportSession) {
    when (state) {
        is ImportState.Recognising ->
            RecognitionProgressDialog(index = state.index, total = state.total, onCancel = session::cancel)
        is ImportState.TooMany ->
            TooManyScreenshotsDialog(
                selected = state.selected,
                limit = state.limit,
                onPickAgain = session::pickAgain,
                onCancel = session::cancel,
            )
        ImportState.Idle, ImportState.Picking, is ImportState.Finished -> Unit
    }
}

/**
 * "Recognising screenshot [index] + 1 of [total]" with a progress indicator and a cancel button. It is
 * modal: a tap outside does nothing, and every back path (the Android system back, the iOS edge
 * swipe) cancels the import, as the button does.
 */
@Composable
fun RecognitionProgressDialog(index: Int, total: Int, onCancel: () -> Unit) {
    // The back dispatch of the app (the iOS edge swipe); on Android the dialog window gets the system
    // back itself and dismisses. Both cancel, and a second cancel does nothing.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = onCancel,
    )
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
            modifier = Modifier.testTag(ImportDialogTags.PROGRESS),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(Res.string.import_progress, index + 1, total),
                    style = MaterialTheme.typography.titleMedium,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.align(Alignment.End).testTag(ImportDialogTags.PROGRESS_CANCEL),
                ) {
                    Text(stringResource(Res.string.action_cancel))
                }
            }
        }
    }
}

/**
 * The user picked [selected] screenshots, more than [limit]: says so and offers to pick again or to
 * cancel the import.
 */
@Composable
fun TooManyScreenshotsDialog(selected: Int, limit: Int, onPickAgain: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        text = { Text(pluralStringResource(Res.plurals.import_too_many, limit, limit, selected)) },
        confirmButton = {
            TextButton(onClick = onPickAgain) { Text(stringResource(Res.string.import_pick_again)) }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.action_cancel)) }
        },
    )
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
