package ws.karmanov.mycashback.ui.app

/**
 * Free text inside a navigation route, kept as lowercase hex of its UTF-8 bytes.
 *
 * Routes are serialised into a URL-like string, where a raw `%`, `/`, `#` or `?` (or a bank literally
 * named "null") could be misread. Hex has none of these, so any text round-trips exactly. The empty
 * string stands for null; an empty text is never carried, since a blank bank name means no prefill.
 */
object RouteText {
    /** [text] as lowercase hex of its UTF-8 bytes; "" for null or an empty text. */
    fun encode(text: String?): String = if (text.isNullOrEmpty()) "" else text.encodeToByteArray().toHexString()

    /**
     * The text [encoded] by [encode]; null for "". A value that is not valid hex (never produced by
     * [encode]) also gives null, so a malformed route opens without a prefill instead of crashing.
     */
    fun decode(encoded: String): String? =
        if (encoded.isEmpty()) null else runCatching { encoded.hexToByteArray() }.getOrNull()?.decodeToString()
}
