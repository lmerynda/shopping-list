package com.lmerynda.shoppinglist.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanCleanupTest {
    private fun clean(vararg lines: String) = cleanScannedLines(lines.map { ScanLine(it) })

    @Test
    fun emptyInputGivesNoItems() {
        assertEquals(emptyList<ScannedItem>(), cleanScannedLines(emptyList()))
        assertEquals(emptyList<ScannedItem>(), clean("", "   ", "\t"))
    }

    @Test
    fun theWhiteboardList() {
        val items = clean("rodzynki", "MĄKA", "OLEJ (!)", "JAJKA 2x", "MASŁO", "CUKIER", "CYTRYNY", "POMIDORY", "CEBULA")
        assertEquals(
            listOf(
                ScannedItem("rodzynki", 1), ScannedItem("MĄKA", 1), ScannedItem("OLEJ", 1), ScannedItem("JAJKA", 2),
                ScannedItem("MASŁO", 1), ScannedItem("CUKIER", 1), ScannedItem("CYTRYNY", 1), ScannedItem("POMIDORY", 1),
                ScannedItem("CEBULA", 1),
            ),
            items,
        )
    }

    @Test
    fun polishLettersSurviveAsWritten() {
        assertEquals(listOf(ScannedItem("ĄŁĘ", 1), ScannedItem("żółć", 3), ScannedItem("ŚLIWKI Ń", 1)), clean("ĄŁĘ", "żółć x3", "ŚLIWKI Ń"))
        // Two Polish letters are a name; one is not.
        assertEquals(ScannedItem("Ął", 1), cleanScannedLine("Ął"))
        assertNull(cleanScannedLine("Ł"))
    }

    @Test
    fun quantityForms() {
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("JAJKA 2x"))
        assertEquals(ScannedItem("JAJKA", 12), cleanScannedLine("JAJKA 12x"))
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("JAJKA x2"))
        assertEquals(ScannedItem("JAJKA", 12), cleanScannedLine("JAJKA x12"))
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("JAJKA 2 x"))
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("JAJKA ×2"))
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("2x JAJKA"))
        assertEquals(ScannedItem("JAJKA", 12), cleanScannedLine("12x JAJKA"))
        assertEquals(ScannedItem("bułki", 6), cleanScannedLine("bułki 6 szt."))
        assertEquals(ScannedItem("bułki", 1), cleanScannedLine("bułki"))
        // Digits that are part of the name are not a quantity.
        assertEquals(ScannedItem("Mleko 3,2%", 1), cleanScannedLine("Mleko 3,2%"))
        assertEquals(ScannedItem("MAX2", 1), cleanScannedLine("MAX2"))
        // Zero is not a quantity to buy; huge numbers are capped.
        assertEquals(ScannedItem("JAJKA", 1), cleanScannedLine("JAJKA 0x"))
        assertEquals(ScannedItem("JAJKA", SCAN_QUANTITY_MAX), cleanScannedLine("JAJKA 999x"))
    }

    @Test
    fun notesAreDropped() {
        assertEquals(ScannedItem("OLEJ", 1), cleanScannedLine("OLEJ (!)"))
        assertEquals(ScannedItem("OLEJ", 1), cleanScannedLine("OLEJ (!"))
        assertEquals(ScannedItem("OLEJ", 1), cleanScannedLine("OLEJ !"))
        // The "(" of a note not read: ML Kit gave "OLEJ )" for "OLEJ (!)" on the full-size whiteboard photo.
        assertEquals(ScannedItem("OLEJ", 1), cleanScannedLine("OLEJ )"))
        assertEquals(ScannedItem("OLEJ", 1), cleanScannedLine("OLEJ !)"))
        assertEquals(ScannedItem("OLEJ", 1), cleanScannedLine("OLEJ l)"))
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("JAJKA 2x !)"))
        // A word in brackets is a whole note, and a long word before ")" is kept as written.
        assertEquals(ScannedItem("ser", 1), cleanScannedLine("ser (żółty)"))
        assertEquals(ScannedItem("Mleko 2%)", 1), cleanScannedLine("Mleko 2%)"))
        assertEquals(ScannedItem("JAJKA", 2), cleanScannedLine("JAJKA 2x (!)"))
        assertEquals(ScannedItem("ser", 1), cleanScannedLine("- ser [żółty]"))
        assertEquals(ScannedItem("chleb", 1), cleanScannedLine("1. chleb"))
    }

    @Test
    fun noteOnlyAndPartialLinesAreLeftOut() {
        assertNull(cleanScannedLine("(!)"))
        assertNull(cleanScannedLine("!!"))
        assertNull(cleanScannedLine("2x"))
        assertNull(cleanScannedLine("- (pilne)"))
        assertNull(cleanScannedLine("POMI-"))
        assertEquals(listOf(ScannedItem("MASŁO", 1)), cleanScannedLines(listOf(ScanLine("CEBU", cutOff = true), ScanLine("MASŁO"))))
    }

    @Test
    fun aRepeatedNameIsKeptOnceWithTheLargerQuantity() {
        assertEquals(listOf(ScannedItem("Jajka", 3), ScannedItem("ser", 1)), clean("Jajka", "ser", "JAJKA x3"))
    }

    @Test
    fun overlongNamesAreLeftOut() {
        assertEquals(ScannedItem("y".repeat(ITEM_NAME_MAX), 1), cleanScannedLine("y".repeat(ITEM_NAME_MAX)))
        assertNull(cleanScannedLine("y".repeat(ITEM_NAME_MAX + 1)))
    }

    @Test
    fun listNameCarriesTheQuantity() {
        assertEquals("JAJKA x2", ScannedItem("JAJKA", 2).listName())
        assertEquals("OLEJ", ScannedItem("OLEJ", 1).listName())
        // It reads back as the same item.
        assertEquals(ScannedItem("JAJKA", 12), cleanScannedLine(ScannedItem("JAJKA", 12).listName()))
    }

    /** The items without their places. */
    private fun placeless(lines: List<ScanLine>) = cleanScannedLines(lines).map { it.copy(box = null) }

    private fun at(text: String, left: Int, top: Int, right: Int, bottom: Int) = ScanLine(text, box = LineBox(left, top, right, bottom))

    @Test
    fun aQuantityWrittenFarRightJoinsItsRow() {
        // ML Kit's reading of tests/fixtures/marker-board.jpg: "2X" is a line of its own, a little higher than JAJKA.
        val lines = listOf(at("OLEJ (!)", 78, 343, 398, 445), at("2X", 563, 456, 634, 509), at("JAJKA", 90, 478, 310, 552), at("wASŁO", 134, 568, 326, 644))
        assertEquals(listOf(ScannedItem("OLEJ", 1), ScannedItem("JAJKA", 2), ScannedItem("wASŁO", 1)), placeless(lines))
        // JAJKA's place takes in its far "2X".
        assertEquals(LineBox(90, 456, 634, 552), cleanScannedLines(lines)[1].box)
    }

    @Test
    fun aQuantityOrNoteOnTheLeftJoinsInReadingOrder() {
        assertEquals(listOf(ScannedItem("ser", 3)), placeless(listOf(at("x3", 10, 100, 60, 140), at("ser", 120, 98, 260, 142))))
        assertEquals(listOf(ScannedItem("ser", 1)), placeless(listOf(at("ser", 120, 98, 260, 142), at("(!)", 300, 100, 340, 140))))
    }

    @Test
    fun aFragmentBetweenRowsJoinsNeither() {
        // Shares under half of either row's height: it stays alone and reads as nothing.
        val lines = listOf(at("ser", 10, 100, 200, 140), at("2x", 400, 130, 450, 170), at("chleb", 10, 160, 200, 200))
        assertEquals(listOf(ScannedItem("ser", 1), ScannedItem("chleb", 1)), placeless(lines))
    }

    @Test
    fun twoNamesSideBySideStayTwoItems() {
        val lines = listOf(at("ser", 10, 100, 200, 140), at("chleb 2x", 400, 100, 600, 140))
        assertEquals(listOf(ScannedItem("ser", 1), ScannedItem("chleb", 2)), placeless(lines))
    }

    @Test
    fun linesWithoutBoxesAreLeftAsTheyAre() {
        assertEquals(listOf(ScannedItem("ser", 1)), clean("ser", "2x"))
    }

    @Test
    fun edgeTouchingBoxes() {
        assertEquals(true, LineBox(0, 100, 50, 140).touchesEdge(900, 1200))
        assertEquals(true, LineBox(100, 100, 897, 140).touchesEdge(900, 1200))
        assertEquals(false, LineBox(100, 100, 800, 140).touchesEdge(900, 1200))
    }
}
