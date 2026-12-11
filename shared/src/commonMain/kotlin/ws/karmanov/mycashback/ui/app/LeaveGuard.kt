package ws.karmanov.mycashback.ui.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.leave_discard
import ws.karmanov.mycashback.ui.resources.leave_keep
import ws.karmanov.mycashback.ui.resources.leave_text
import ws.karmanov.mycashback.ui.resources.leave_title

/**
 * A holder whose screen must not be left with unsaved changes. Every back path calls
 * [requestLeave]; the holder answers with its own "leave" event at once when nothing changed, or
 * sets its confirm-leave flag and waits for [confirmLeave] or [cancelLeave].
 */
interface LeaveGuarded {
    /** Asks to leave the screen. */
    fun requestLeave()

    /** The user agreed to discard the changes. */
    fun confirmLeave()

    /** The user chose to stay; the input is kept. */
    fun cancelLeave()
}

/**
 * Routes every back path of a leave-guarded screen through [guard]:
 *
 * - [content] gets the action for the top-bar back arrow, which calls [LeaveGuarded.requestLeave];
 * - a [NavigationBackHandler] calls the same action for the Android system back button and gesture and the
 *   iOS edge swipe;
 * - while [confirmLeave] is set, a discard dialog asks the user.
 *
 * Nothing here pops the back stack. The screen pops only when its holder emits its "leave" event,
 * so a screen with changes is never left without asking.
 */
@Composable
fun LeaveGuard(
    guard: LeaveGuarded,
    confirmLeave: Boolean,
    content: @Composable (onBack: () -> Unit) -> Unit,
) {
    val onBack = guard::requestLeave
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = onBack,
    )
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = guard::cancelLeave,
            title = { Text(stringResource(Res.string.leave_title)) },
            text = { Text(stringResource(Res.string.leave_text)) },
            confirmButton = {
                TextButton(onClick = guard::confirmLeave) { Text(stringResource(Res.string.leave_discard)) }
            },
            dismissButton = {
                TextButton(onClick = guard::cancelLeave) { Text(stringResource(Res.string.leave_keep)) }
            },
        )
    }
    content(onBack)
}
