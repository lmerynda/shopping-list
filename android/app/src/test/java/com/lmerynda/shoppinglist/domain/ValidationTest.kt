package com.lmerynda.shoppinglist.domain

import com.lmerynda.shoppinglist.db.isMine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ValidationTest {
    @Test
    fun listNameBoundaries() {
        assertNull(validListName(""))
        assertNull(validListName("    "))
        assertNull(validListName("\t\n "))
        assertEquals("a", validListName("a"))
        assertEquals("a", validListName("  a  "))
        assertEquals("x".repeat(80), validListName("x".repeat(80)))
        assertEquals("x".repeat(80), validListName("  " + "x".repeat(80) + "  "))
        assertNull(validListName("x".repeat(81)))
        assertEquals("Zakupy na weekend ąę", validListName(" Zakupy na weekend ąę "))
    }

    @Test
    fun itemNameBoundaries() {
        assertNull(validItemName(""))
        assertNull(validItemName("   "))
        assertEquals("M", validItemName("M"))
        assertEquals("y".repeat(120), validItemName("y".repeat(120)))
        assertNull(validItemName("y".repeat(121)))
        assertEquals("Jabłka", validItemName("  Jabłka "))
        // Inner whitespace is kept for display; only the normalized name collapses it.
        assertEquals("Whole   milk", validItemName("Whole   milk"))
    }

    @Test
    fun timestampsAreIsoUtcWithMillis() {
        assertEquals("2026-11-25T10:00:00.000Z", isoTimestamp(Instant.parse("2026-11-25T10:00:00Z")))
        assertEquals("2026-11-25T10:00:00.123Z", isoTimestamp(Instant.parse("2026-11-25T10:00:00.123456Z")))
        assertEquals("1970-01-01T00:00:00.000Z", isoTimestamp(Instant.EPOCH))
    }

    @Test
    fun aListIsMineWithoutOwnerOrWhenTheAccountOwnsIt() {
        assertTrue(isMine(null, null))
        assertTrue(isMine(null, 7))
        assertTrue(isMine(7, 7))
        assertFalse(isMine(7, 8))
        assertFalse(isMine(7, null))
        assertFalse(isMine(0, null))
    }
}
