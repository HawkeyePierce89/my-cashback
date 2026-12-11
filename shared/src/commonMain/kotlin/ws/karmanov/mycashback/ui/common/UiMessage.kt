package ws.karmanov.mycashback.ui.common

import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.ui.importing.ScreenshotFailure

/**
 * Something the app tells the user. Holders emit these instead of text; one composable maps each
 * value to a string resource.
 */
sealed interface UiMessage {
    /** Storage failed unexpectedly; nothing was changed. */
    data object StorageFailure : UiMessage

    /** The chosen month can no longer be written: only the current month and the next one can. */
    data object MonthNotWritable : UiMessage

    /** The bank name is empty. */
    data object EmptyBankName : UiMessage

    /** Another bank, named [otherName], already has this name. */
    data class BankNameTaken(val otherName: String) : UiMessage

    /** The bank no longer exists. */
    data object BankNotFound : UiMessage

    /** The rule no longer exists. */
    data object RuleNotFound : UiMessage

    /** The chosen category is not in the dictionary. */
    data object UnknownCategory : UiMessage

    /** The category name is empty. */
    data object EmptyCategoryName : UiMessage

    /** The import row at [index] (zero-based) cannot be saved; nothing was saved. */
    data class InvalidEntry(val index: Int) : UiMessage

    /** The screenshots could not be read. */
    data class ScreenshotFailed(val reason: ScreenshotFailure) : UiMessage

    /** Nothing was recognised on the screenshots. */
    data object NothingRecognised : UiMessage
}

/** The message for a store error. Exhaustive: a new [StoreError] does not compile until it is mapped. */
fun StoreError.toUiMessage(): UiMessage =
    when (this) {
        is StoreError.MonthNotWritable -> UiMessage.MonthNotWritable
        StoreError.EmptyBankName -> UiMessage.EmptyBankName
        is StoreError.BankNameTaken -> UiMessage.BankNameTaken(other.name)
        is StoreError.BankNotFound -> UiMessage.BankNotFound
        is StoreError.RuleNotFound -> UiMessage.RuleNotFound
        is StoreError.UnknownCategory -> UiMessage.UnknownCategory
        StoreError.EmptyCategoryName -> UiMessage.EmptyCategoryName
        is StoreError.InvalidEntry -> UiMessage.InvalidEntry(index)
    }
