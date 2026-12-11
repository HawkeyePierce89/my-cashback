package ws.karmanov.mycashback.ui.importing

import ws.karmanov.mycashback.core.importing.CashbackImport
import ws.karmanov.mycashback.ui.testing.realPages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PendingImportsTest {
    private val first = CashbackImport.entries(realPages("rows-dark", "vision"))
    private val second = CashbackImport.entries(realPages("tiles-2col", "paddle"))

    @Test
    fun putReadAndRemove() {
        val imports = PendingImports()
        assertTrue(first.isNotEmpty())

        val id = imports.put(first)
        assertEquals(first, imports[id])

        imports.remove(id)
        assertNull(imports[id])
        imports.remove(id)
        assertNull(imports[id])
    }

    @Test
    fun everyImportGetsItsOwnId() {
        val imports = PendingImports()
        val a = imports.put(first)
        val b = imports.put(second)
        val c = imports.put(first)

        assertEquals(3, setOf(a, b, c).size)
        assertEquals(first, imports[a])
        assertEquals(second, imports[b])

        imports.remove(a)
        val d = imports.put(second)
        assertNotEquals(a, d)
        assertNull(imports[a])
        assertEquals(first, imports[c])
    }

    @Test
    fun unknownIdReadsNothing() {
        assertNull(PendingImports()[42])
    }
}
