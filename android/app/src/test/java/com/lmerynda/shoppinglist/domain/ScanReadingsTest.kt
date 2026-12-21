package com.lmerynda.shoppinglist.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The whole phone pipeline (rows joined, cleanup, dictionary check) on what ML Kit really read from the fixture photos
 * on the emulator (resources/scan-readings, logged by the app under the tag ScanReading). marker-board-contrast and
 * -sharp are readings of the board before its BATERIE AA line, run through a grayscale-and-contrast filter: they read no
 * better than the photo itself, so the app doesn't filter photos.
 */
class ScanReadingsTest {
    private fun reading(name: String): List<ScanLine> {
        val json = JSONObject(javaClass.getResource("/scan-readings/$name.json")!!.readText())
        val width = json.getInt("width")
        val height = json.getInt("height")
        val lines = json.getJSONArray("lines")
        return (0 until lines.length()).map { lines.getJSONObject(it) }
            .map { line ->
                val b = line.getJSONArray("box")
                val box = LineBox(b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3))
                ScanLine(line.getString("text"), box.touchesEdge(width, height), box)
            }
            .sortedBy { (it.box!!.top + it.box!!.bottom) / 2 }
    }

    private fun scan(name: String) = checkScannedItems(cleanScannedLines(reading(name)), ScanVocabulary(emptyList()))

    // rodzynki is in lowercase on the board, the rest in capitals.
    private val board = listOf(
        "rodzynki" to 1, "MĄKA" to 1, "OLEJ" to 1, "JAJKA" to 2, "MASŁO" to 1, "CUKIER" to 1, "CYTRYNY" to 1, "POMIDORY" to 1, "CEBULA" to 1,
    )

    @Test
    fun theMarkerBoardReadsAsWrittenWithTheHeadingGoneAndTheFarQuantityKept() {
        val items = scan("marker-board")
        assertEquals(board + ("BATERIE AA" to 1), items.map { it.item.name to it.item.quantity })
        assertEquals(listOf("BATERIE AA"), items.filter { it.check == ScanCheck.Unsure }.map { it.item.name })
        for (name in listOf("marker-board-contrast", "marker-board-sharp")) {
            // The sharpened photo lost MĄKA in ML Kit itself: no line for it at all.
            val expected = if (name == "marker-board-sharp") board.filter { it.first != "MĄKA" } else board
            val filtered = scan(name)
            assertEquals(name, expected, filtered.map { it.item.name to it.item.quantity })
            assertEquals(name, emptyList<ScanCandidate>(), filtered.filter { it.check == ScanCheck.Unsure })
        }
    }

    @Test
    fun theMarkerBoardRawLinesMisreadAndDropTheQuantity() {
        // What the review used to show for the same reading: misread, the heading kept, "2X" lost.
        assertEquals(
            listOf("ZAKUPY PL", "rodeynki", "WAKA", "OLEJ (! )", "2X", "JAJKA", "WASŁO", "cUkIER", "CATRY NY", "POMTDORY", "CEBULA", "BATERIE AA"),
            reading("marker-board").map { it.text },
        )
        val snapped = scan("marker-board").filter { it.check is ScanCheck.Snapped }.map { (it.check as ScanCheck.Snapped).read }
        // "cUkIER" is CUKIER in another case: no "Read as".
        assertEquals(listOf("rodeynki", "WAKA", "WASŁO", "CATRY NY", "POMTDORY"), snapped)
    }

    @Test
    fun theWhiteboardList() {
        assertEquals(
            listOf("rodzynki" to 1, "MĄKA" to 1, "OLEJ" to 1, "JAJKA" to 2, "MASŁO" to 1, "CUKIER" to 1, "CYTRYNY" to 1, "POMIDORY" to 1, "CEBULA" to 1),
            scan("whiteboard-list").map { it.item.name to it.item.quantity },
        )
    }

    @Test
    fun theMarkerBoardAgainstTheShoppersOwnItemsTakesTheirSpelling() {
        val items = checkScannedItems(cleanScannedLines(reading("marker-board")), ScanVocabulary(SHOPPER_ITEMS))
        assertEquals(
            listOf(
                "Rodzynki" to 1, "Mąka" to 1, "Olej" to 1, "Jajka" to 2, "Masło" to 1, "Cukier" to 1, "Cytryny" to 1,
                "Pomidory" to 1, "Cebula" to 1, "BATERIE AA" to 1,
            ),
            items.map { it.item.name to it.item.quantity },
        )
        assertEquals(listOf("BATERIE AA"), items.filter { it.check == ScanCheck.Unsure }.map { it.item.name })
    }

    @Test
    fun theShoppersPhoneReading() {
        // The lines the official app showed for a real whiteboard on 2026-12-13 (the photo itself stays out of the repo).
        val read = listOf("rodyni", "MAKA", "OLE J", "JAKA", "CuulER", "CyTRYNY", "CEDULA", "ZAKUpy PL")
        val items = checkScannedItems(cleanScannedLines(read.map { ScanLine(it) }), ScanVocabulary(emptyList()))
        // ZAKUpy PL came last there: a line opening with "zakupy" itself is a heading wherever it is.
        assertEquals(listOf("rodzynki", "MĄKA", "OLEJ", "JAJKA", "CUKIER", "CYTRYNY", "CEBULA"), items.map { it.item.name })
        assertEquals(emptyList<ScanCandidate>(), items.filter { it.check == ScanCheck.Unsure })
    }

    /**
     * field-whiteboard: a real whiteboard the shopper scanned on 2026-12-13 (rodzynki, MĄKA, OLEJ (!), JAJKA with "2x"
     * far right, MASŁO, CUKIER, CYTRYNY, POMIDORY, CEBULA; glare beside JAJKA and MASŁO), read by the dev app's bundled
     * ML Kit 16.0.1 on the emulator. ML Kit returned no line at all for OLEJ, MASŁO, POMIDORY or the 2x, so they can't
     * come back: nothing was dropped by the cleanup. Fed back as crops, contrast-stretched, thresholded, blurred or
     * scaled, MASŁO, POMIDORY and the 2x still read as nothing (OLEJ did read alone), so the app runs no second pass.
     */
    @Test
    fun theFieldWhiteboardKeepsEveryLineMLKitReturned() {
        assertEquals(listOf("rodunki", "MAKA", "JAKA", "CuuER", "CyTRYSY", "CEDUUA"), reading("field-whiteboard").map { it.text })
        val items = scan("field-whiteboard")
        assertEquals(
            listOf("rodzynki" to 1, "MĄKA" to 1, "JAJKA" to 1, "CUKIER" to 1, "CYTRYNY" to 1, "CEBULA" to 1),
            items.map { it.item.name to it.item.quantity },
        )
        assertEquals(emptyList<ScanCandidate>(), items.filter { it.check == ScanCheck.Unsure })
        // The shopper's own items held "Maka" and "Cukeir": they come back in the dictionary's spelling.
        val own = ScanVocabulary(listOf("Rodzynki", "Maka", "Olej", "Jajka", "Cukeir", "Cytryny", "Cebula"))
        val mine = checkScannedItems(cleanScannedLines(reading("field-whiteboard")), own)
        assertEquals(listOf("Rodzynki", "Mąka", "Jajka", "Cukier", "Cytryny", "Cebula"), mine.map { it.item.name })
        assertEquals(listOf("rodunki", "MAKA", "JAKA", "CuuER", "CyTRYSY", "CEDUUA"), mine.map { (it.check as ScanCheck.Snapped).read })
    }

    @Test
    fun theFieldWhiteboardAsThePhoneReadIt() {
        // The official app (Play services ML Kit 19.0.2) on the same photo, as its review showed it ("Read as" lines;
        // the log line was gone before it was pulled): OLEJ read too, MASŁO, POMIDORY and the 2x not.
        val read = listOf("rodynki", "MAKA", "OLEJ", "JAKA", "CuuER", "CyTRYSY", "CEDUCA")
        val own = ScanVocabulary(listOf("Rodzynki", "Maka", "Olej", "Jajka", "Cukeir", "Cytryny", "Cebula"))
        val items = checkScannedItems(read.map { ScannedItem(it, 1) }, own)
        assertEquals(listOf("Rodzynki", "Mąka", "Olej", "Jajka", "Cukier", "Cytryny", "Cebula"), items.map { it.item.name })
        assertEquals(ScanCheck.Known, items[2].check) // OLEJ as Olej: case only
        assertEquals(
            listOf("rodzynki", "MĄKA", "OLEJ", "JAJKA", "CUKIER", "CYTRYNY", "CEBULA"),
            checkScannedItems(read.map { ScannedItem(it, 1) }, ScanVocabulary(emptyList())).map { it.item.name },
        )
    }

    // Where nothing was read: the table on the "Better scan" spec page.

    private val width = 1000
    private val height = 4000

    /** The review, top to bottom, with "_" for an unread spot. */
    private fun review(lines: List<ScanLine>, width: Int = this.width, height: Int = this.height) =
        scanRows(lines, ScanVocabulary(emptyList()), width, height).map { if (it is ScanRow.Read) it.candidate.item.name else "_" }

    /** Lines 100 apart and 60 high; a null is a line the phone lost. */
    private fun list(vararg names: String?) =
        names.mapIndexedNotNull { row, name -> name?.let { ScanLine(it, box = LineBox(100, 100 * row + 20, 500, 100 * row + 80)) } }

    @Test
    fun everyLineLostOnTheFiveReadingsLeavesASpotAndNoOtherSpotShows() {
        assertEquals(
            listOf("rodzynki", "MĄKA", "_", "JAJKA", "_", "CUKIER", "CYTRYNY", "_", "CEBULA"), // OLEJ, MASŁO, POMIDORY
            review(reading("field-whiteboard"), 1538, 2048),
        )
        assertEquals(
            listOf("rodzynki", "_", "OLEJ", "JAJKA", "MASŁO", "CUKIER", "CYTRYNY", "POMIDORY", "CEBULA"), // MĄKA
            review(reading("marker-board-sharp"), 900, 1200),
        )
        assertEquals(board.map { it.first } + "BATERIE AA", review(reading("marker-board"), 900, 1200))
        assertEquals(board.map { it.first }, review(reading("marker-board-contrast"), 900, 1200))
        assertEquals(board.map { it.first }, review(reading("whiteboard-list"), 600, 800))
    }

    @Test
    fun theStripsOnTheRealBoardHoldTheHandwriting() {
        val rows = scanRows(reading("field-whiteboard"), ScanVocabulary(emptyList()), 1538, 2048)
        // Where the lost words are on the photo, measured by hand: OLEJ, MASŁO, POMIDORY.
        val written = listOf(LineBox(265, 575, 705, 755), LineBox(330, 1000, 765, 1170), LineBox(280, 1640, 1155, 1790))
        val spots = rows.filterIsInstance<ScanRow.Unread>().map { it.strip }
        assertEquals(3, spots.size)
        for ((word, strip) in written.zip(spots)) {
            assertTrue("$word in $strip", strip.left <= word.left && strip.top <= word.top && strip.right >= word.right && strip.bottom >= word.bottom)
        }
        // JAJKA's lost "2x", far right (its middle at 1220, 925), is still on JAJKA's strip.
        val eggs = rows[3].strip!!
        assertTrue("$eggs", eggs.right >= 1340 && 925 in eggs.top..eggs.bottom)
    }

    @Test
    fun noLinesNoRows() {
        assertEquals(emptyList<String>(), review(emptyList()))
        assertEquals(emptyList<LineBox>(), findUnreadSpots(emptyList()))
        // Lines without places, or a list lying on one height, can't show a gap.
        assertEquals(listOf("ser", "mleko", "chleb", "masło"), review(listOf("ser", "mleko", "chleb", "masło").map { ScanLine(it) }))
        assertEquals(emptyList<LineBox>(), findUnreadSpots(List(5) { ScanLine("ser", box = LineBox(100 * it, 20, 100 * it + 90, 80)) }))
    }

    @Test
    fun noSpotUnderFourRows() {
        assertEquals(listOf("ser", "mleko", "chleb"), review(list("ser", "mleko", null, "chleb")))
        assertEquals(listOf("ser", "mleko", "_", "chleb", "masło"), review(list("ser", "mleko", null, "chleb", "masło")))
    }

    @Test
    fun aStepIsASpotOnlyAboveOnePointSixOfTheUsualOne() {
        fun steps(last: Int) = findUnreadSpots(listOf(0, 100, 200, 200 + last).map { ScanLine("ser", box = LineBox(100, it, 500, it + 60)) }).size
        assertEquals(0, steps(160))
        assertEquals(1, steps(161))
    }

    @Test
    fun aLostFirstOrLastLineLeavesNoSpot() {
        assertEquals(listOf("mleko", "chleb", "masło", "ryż"), review(list(null, "mleko", "chleb", "masło", "ryż")))
        assertEquals(listOf("ser", "mleko", "chleb", "masło"), review(list("ser", "mleko", "chleb", "masło", null)))
        // Under a heading that was read, a lost first line does.
        assertEquals(listOf("_", "mleko", "chleb", "masło"), review(list("ZAKUPY", null, "mleko", "chleb", "masło")))
    }

    @Test
    fun linesLostInARowAreOneSpotAndTwelveSpotsAreTwelve() {
        assertEquals(listOf("ser", "mleko", "_", "chleb", "masło"), review(list("ser", "mleko", null, null, null, "chleb", "masło")))
        val words = GROCERY_WORDS.filter { it.length > 5 }.distinctBy { foldForMatch(it) }.take(40)
        val lines = list(*words.mapIndexed { i, word -> word.takeUnless { i in 3..36 && i % 3 == 0 } }.toTypedArray())
        assertEquals(12, findUnreadSpots(lines).size)
        assertEquals(words.mapIndexed { i, word -> if (i in 3..36 && i % 3 == 0) "_" else word }, review(lines))
    }

    @Test
    fun aRowWithNoNameLeftIsASpot() {
        // A lone "12x" whose item was lost, and a line of which the photo's edge left only a part.
        val quantity = list("żurek", "mąka", "12x", "śledź", "gruszki")
        assertEquals(listOf("_"), review(quantity).filter { it == "_" })
        assertEquals("_", review(quantity)[2])
        val cut = list("ser", "mleko", "asło", "chleb", "ryż").map { if (it.text == "asło") it.copy(cutOff = true) else it }
        assertEquals(listOf("ser", "mleko", "_", "chleb", "ryż"), review(cut))
    }

    @Test
    fun polishLettersAndTwoDigitQuantitiesAreRowsLikeAnyOther() {
        assertEquals(listOf("żółty ser", "śmietana", "_", "łosoś", "mąka"), review(list("żółty ser", "śmietana 12x", null, "łosoś x10", "mąka")))
    }

    @Test
    fun twoNamesSideBySideAreOneRow() {
        val lines = list("ser", "mleko", null, "chleb", "masło") + ScanLine("ryż", box = LineBox(600, 25, 800, 85))
        assertEquals(1, findUnreadSpots(lines.sortedBy { it.box!!.middle }).size)
    }
}
