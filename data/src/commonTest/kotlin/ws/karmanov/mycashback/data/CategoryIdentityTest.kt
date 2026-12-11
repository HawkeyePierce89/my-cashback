package ws.karmanov.mycashback.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class CategoryIdentityTest {
    @Test
    fun knownIdNeverEqualsUnknownKeyWithTheSameSpelling() {
        assertNotEquals(CategoryIdentity.known("taxi"), CategoryIdentity.unknown("taxi"))
        assertNotEquals(CategoryIdentity.known("taxi").value, CategoryIdentity.unknown("taxi").value)
    }

    @Test
    fun prefixesCannotBeForgedThroughTheOtherKind() {
        // An unknown key that looks like a known identity still carries the unknown prefix.
        assertNotEquals(CategoryIdentity.known("taxi"), CategoryIdentity.unknown("id:taxi"))
        assertNotEquals(CategoryIdentity.unknown("taxi"), CategoryIdentity.known("key:taxi"))
    }

    @Test
    fun storedForm() {
        assertEquals("id:taxi", CategoryIdentity.known("taxi").value)
        assertEquals("key:такси москва", CategoryIdentity.unknown("такси москва").value)
    }

    @Test
    fun sameKindAndTextIsTheSameIdentity() {
        assertEquals(CategoryIdentity.known("taxi"), CategoryIdentity.known("taxi"))
        assertEquals(CategoryIdentity.unknown("кино"), CategoryIdentity.unknown("кино"))
    }
}
