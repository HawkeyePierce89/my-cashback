package ws.karmanov.mycashback.ui.app

/**
 * Free text inside a navigation route, kept as lowercase hex of its UTF-8 bytes.
 *
 * Routes are serialised into a URL-like string, where a raw `%`, `/`, `#` or `?` (or a bank literally
 * named "null") could be misread. Hex has none of these, so any text round-trips exactly. The empty
 * string stands for null; an empty text is never carried, since a blank bank name means no prefill.
 */
object RouteText {
    private const val DIGITS = "0123456789abcdef"

    /** [text] as lowercase hex of its UTF-8 bytes; "" for null or an empty text. */
    fun encode(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val bytes = text.encodeToByteArray()
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            out.append(DIGITS[value shr 4]).append(DIGITS[value and 0x0f])
        }
        return out.toString()
    }

    /**
     * The text [encoded] by [encode]; null for "". A value that is not valid hex (never produced by
     * [encode]) also gives null, so a malformed route opens without a prefill instead of crashing.
     */
    fun decode(encoded: String): String? {
        if (encoded.isEmpty() || encoded.length % 2 != 0) return null
        val bytes = ByteArray(encoded.length / 2)
        for (i in bytes.indices) {
            val high = DIGITS.indexOf(encoded[2 * i])
            val low = DIGITS.indexOf(encoded[2 * i + 1])
            if (high < 0 || low < 0) return null
            bytes[i] = ((high shl 4) or low).toByte()
        }
        return bytes.decodeToString()
    }
}
