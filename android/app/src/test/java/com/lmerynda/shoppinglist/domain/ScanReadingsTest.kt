package com.lmerynda.shoppinglist.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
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
}
