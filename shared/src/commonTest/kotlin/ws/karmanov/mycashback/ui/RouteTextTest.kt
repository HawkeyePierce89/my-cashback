package ws.karmanov.mycashback.ui

import kotlinx.datetime.YearMonth
import ws.karmanov.mycashback.ui.app.Route
import ws.karmanov.mycashback.ui.app.RouteText
import ws.karmanov.mycashback.ui.overview.AddPrefill
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteTextTest {
    private val samples = listOf(
        "null", "%", "/", "#", "?", "50%/#1?", "%20", "a&b=c", " ", "  Альфа  ",
        "Тинькофф", "Ёлка", "Банк 🏦", "👨‍👩‍👧", "日本", "\\", "\"'", "\n",
    )

    @Test
    fun specialStringsCyrillicAndEmojiRoundTripExactly() {
        for (text in samples) {
            val encoded = RouteText.encode(text)
            assertTrue(encoded.all { it in '0'..'9' || it in 'a'..'f' }, "only lowercase hex for \"$text\": $encoded")
            assertEquals(text, RouteText.decode(encoded), "round trip of \"$text\"")
        }
    }

    @Test
    fun theEncodingIsTheHexOfTheUtf8Bytes() {
        assertEquals("6e756c6c", RouteText.encode("null"))
        assertEquals("2f", RouteText.encode("/"))
        assertEquals("d090", RouteText.encode("А"))
        assertEquals("f09f8fa6", RouteText.encode("🏦"))
    }

    @Test
    fun nullAndEmptyAreTheEmptyString() {
        assertEquals("", RouteText.encode(null))
        assertEquals("", RouteText.encode(""))
        assertNull(RouteText.decode(""))
    }

    @Test
    fun malformedValuesDecodeToNull() {
        assertNull(RouteText.decode("a"))
        assertNull(RouteText.decode("zz"))
        assertNull(RouteText.decode("6g"))
    }

    @Test
    fun theRoutesCarryTheEncodedBankAndDecodeIt() {
        val month = YearMonth(2026, 12)
        for (bank in listOf("null", "50%/#1?", "Альфа 🏦")) {
            val editor = Route.RuleEditor.new(AddPrefill(bank, month))
            assertEquals(RouteText.encode(bank), editor.bankText)
            assertEquals(bank, editor.bankName)
            assertEquals("2026-12", editor.month)

            val confirmation = Route.ImportConfirmation.of(7, AddPrefill(bank, null))
            assertEquals(bank, confirmation.bankName)
            assertNull(confirmation.month)
        }
        assertNull(Route.RuleEditor.new(AddPrefill()).bankName)
        assertEquals("", Route.RuleEditor.new(AddPrefill()).bankText)
        assertNull(Route.ImportConfirmation.of(1, AddPrefill()).bankName)
    }
}
