package ws.karmanov.mycashback.ui

import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.data.Bank
import ws.karmanov.mycashback.data.BankId
import ws.karmanov.mycashback.data.RuleId
import ws.karmanov.mycashback.data.StoreError
import ws.karmanov.mycashback.ui.common.UiMessage
import ws.karmanov.mycashback.ui.common.toUiMessage
import kotlin.test.Test
import kotlin.test.assertEquals

class UiMessageTest {
    @Test
    fun everyStoreErrorMapsToAMessage() {
        // One value of every StoreError subtype. The mapping's `when` is exhaustive, so a new subtype
        // fails to compile there; this list states the expected message for each existing one.
        val expected: List<Pair<StoreError, UiMessage>> = listOf(
            StoreError.MonthNotWritable(YearMonth(2026, 10), YearMonth(2026, 12)) to UiMessage.MonthNotWritable,
            StoreError.EmptyBankName to UiMessage.EmptyBankName,
            StoreError.BankNameTaken(Bank(BankId(3), "Альфа")) to UiMessage.BankNameTaken("Альфа"),
            StoreError.BankNotFound(BankId(1)) to UiMessage.BankNotFound,
            StoreError.RuleNotFound(RuleId(2)) to UiMessage.RuleNotFound,
            StoreError.UnknownCategory("nope") to UiMessage.UnknownCategory,
            StoreError.EmptyCategoryName to UiMessage.EmptyCategoryName,
            StoreError.InvalidEntry(4) to UiMessage.InvalidEntry(4),
        )
        for ((error, message) in expected) {
            assertEquals(message, error.toUiMessage(), "$error")
        }
        assertEquals(8, expected.map { it.first::class }.distinct().size)
    }
}
