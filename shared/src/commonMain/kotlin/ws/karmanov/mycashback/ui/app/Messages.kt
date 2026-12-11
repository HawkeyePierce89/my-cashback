package ws.karmanov.mycashback.ui.app

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.launch
import kotlinx.datetime.YearMonth
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import ws.karmanov.mycashback.core.parser.Percent
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.formatMonth
import ws.karmanov.mycashback.ui.common.formatPercent
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure
import ws.karmanov.mycashback.ui.resources.Res
import ws.karmanov.mycashback.ui.resources.message_bank_name_taken
import ws.karmanov.mycashback.ui.resources.message_bank_not_found
import ws.karmanov.mycashback.ui.resources.message_empty_bank_name
import ws.karmanov.mycashback.ui.resources.message_empty_category_name
import ws.karmanov.mycashback.ui.resources.message_image_unreadable
import ws.karmanov.mycashback.ui.resources.message_invalid_entry
import ws.karmanov.mycashback.ui.resources.message_month_not_writable
import ws.karmanov.mycashback.ui.resources.message_nothing_recognised
import ws.karmanov.mycashback.ui.resources.message_recognition_failed
import ws.karmanov.mycashback.ui.resources.message_rule_not_found
import ws.karmanov.mycashback.ui.resources.message_storage_failure
import ws.karmanov.mycashback.ui.resources.message_unknown_category
import ws.karmanov.mycashback.ui.resources.month_names
import ws.karmanov.mycashback.ui.resources.percent_pattern
import ws.karmanov.mycashback.ui.resources.percent_up_to

/** A string resource and the arguments for its placeholders. */
private class ResourceText(val resource: StringResource, vararg val args: Any)

/** The resource for [message]. Exhaustive: a new [UiMessage] does not compile until it is mapped. */
private fun resourceOf(message: UiMessage): ResourceText =
    when (message) {
        UiMessage.StorageFailure -> ResourceText(Res.string.message_storage_failure)
        UiMessage.MonthNotWritable -> ResourceText(Res.string.message_month_not_writable)
        UiMessage.EmptyBankName -> ResourceText(Res.string.message_empty_bank_name)
        is UiMessage.BankNameTaken -> ResourceText(Res.string.message_bank_name_taken, message.otherName)
        UiMessage.BankNotFound -> ResourceText(Res.string.message_bank_not_found)
        UiMessage.RuleNotFound -> ResourceText(Res.string.message_rule_not_found)
        UiMessage.UnknownCategory -> ResourceText(Res.string.message_unknown_category)
        UiMessage.EmptyCategoryName -> ResourceText(Res.string.message_empty_category_name)
        // Rows are numbered from one for the user.
        is UiMessage.InvalidEntry -> ResourceText(Res.string.message_invalid_entry, message.index + 1)
        is UiMessage.ScreenshotFailed -> when (message.reason) {
            ScreenshotFailure.IMAGE_UNREADABLE -> ResourceText(Res.string.message_image_unreadable)
            ScreenshotFailure.RECOGNITION_FAILED -> ResourceText(Res.string.message_recognition_failed)
        }
        UiMessage.NothingRecognised -> ResourceText(Res.string.message_nothing_recognised)
    }

/** The text the user reads for [message]. */
@Composable
fun messageText(message: UiMessage): String {
    val text = resourceOf(message)
    return stringResource(text.resource, *text.args)
}

/** The snackbar host every screen's scaffold shows; the app root provides it. */
val LocalSnackbarHostState: ProvidableCompositionLocal<SnackbarHostState> =
    staticCompositionLocalOf { SnackbarHostState() }

/**
 * Shows [message] in the app snackbar when it is set, then calls [onShown] at once, so the holder
 * clears it and the same message can be shown again later.
 */
@Composable
fun MessageEffect(message: UiMessage?, onShown: () -> Unit) {
    val snackbar = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val text = message?.let { messageText(it) }
    val currentOnShown = rememberUpdatedState(onShown)
    LaunchedEffect(message, text) {
        if (message != null && text != null) {
            scope.launch { snackbar.showSnackbar(text) }
            currentOnShown.value()
        }
    }
}

/** [month] as the user reads it: the month name from resources and the year. */
@Composable
fun monthTitle(month: YearMonth): String = formatMonth(month, stringArrayResource(Res.array.month_names))

/** [percent] as the user reads it: "5%", "1,5%" or, for an "up to" rate, the up-to word before it. */
@Composable
fun percentText(percent: Percent, upTo: Boolean): String =
    formatPercent(
        percent,
        upTo,
        percentPattern = stringResource(Res.string.percent_pattern),
        upToPrefix = stringResource(Res.string.percent_up_to),
    )
