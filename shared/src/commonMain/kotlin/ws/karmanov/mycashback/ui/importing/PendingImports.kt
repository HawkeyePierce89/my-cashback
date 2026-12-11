package ws.karmanov.mycashback.ui.importing

import ws.karmanov.mycashback.core.importing.ImportedEntry

/**
 * The recognised entries of imports waiting for confirmation, by import id. The confirmation route
 * carries only the id, so the entries never pass through navigation arguments.
 *
 * Held in memory for the life of the process and used from the main thread only.
 */
class PendingImports {
    private val imports = mutableMapOf<Long, List<ImportedEntry>>()
    private var nextId = 1L

    /** Keeps [entries] and returns a new id for them, distinct from every id given out before. */
    fun put(entries: List<ImportedEntry>): Long {
        val id = nextId++
        imports[id] = entries
        return id
    }

    /** The entries kept under [id], or null when there are none (never put, or removed). */
    operator fun get(id: Long): List<ImportedEntry>? = imports[id]

    /** Forgets the entries kept under [id]. Does nothing when there are none. */
    fun remove(id: Long) {
        imports.remove(id)
    }
}
