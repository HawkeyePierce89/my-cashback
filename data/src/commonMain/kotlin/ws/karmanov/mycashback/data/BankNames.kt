package ws.karmanov.mycashback.data

/**
 * The display form of a bank name: trimmed, with every whitespace run collapsed to one space.
 * An empty result means the name is empty.
 */
internal fun bankDisplayName(raw: String): String = collapseWhitespace(raw)

/** [raw] trimmed, with every whitespace run collapsed to one space. */
internal fun collapseWhitespace(raw: String): String = buildString(raw.length) {
    var pendingSpace = false
    for (char in raw) {
        if (char.isWhitespace()) {
            pendingSpace = isNotEmpty()
        } else {
            if (pendingSpace) append(' ')
            pendingSpace = false
            append(char)
        }
    }
}

/**
 * The key two bank names are compared by: the display form (see [bankDisplayName]) lower-cased,
 * with `ё` folded to `е`. "Альфа", " альфа " and "АЛЬФА" have the same key.
 */
internal fun bankMatchKey(displayName: String): String = foldRussian(displayName)
