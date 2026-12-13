package com.lmerynda.shoppinglist.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanVocabularyTest {
    private val builtIn = ScanVocabulary(emptyList())
    private fun snap(read: String, vocabulary: ScanVocabulary = builtIn) = vocabulary.match(read)?.word

    @Test
    fun exactWordSnapsToItselfAtFullSimilarity() {
        assertEquals("jajka", snap("jajka"))
        assertEquals(1.0, builtIn.match("CUKIER")!!.similarity, 0.0)
    }

    @Test
    fun polishLettersDontCount() {
        assertEquals("mąka", snap("MAKA"))
        assertEquals("masło", snap("MASLO"))
        assertEquals("żelatyna", snap("zelatyna"))
        assertEquals(1.0, scanSimilarity("MASLO", "masło"), 0.0)
        assertEquals("abcdef", foldForMatch("ĄBĆ dęf"))
    }

    @Test
    fun oneAndTwoEdits() {
        assertEquals("jajka", snap("JAKA")) // one dropped letter in five: 0.8
        assertEquals("cebula", snap("CEDULA")) // b read as d, a lookalike: 0.92
        assertEquals("cukier", snap("CuulER")) // a lookalike and a wrong letter: 0.75
        assertEquals("rodzynki", snap("rodyni")) // two dropped letters in eight: 0.75
        assertEquals(0.75, scanSimilarity("rodyni", "rodzynki"), 1e-9)
        assertNull(snap("CZUKIERY")) // two extra letters: the word is too short for the reading
    }

    @Test
    fun shortWords() {
        assertEquals("ser", snap("SER"))
        assertNull(snap("SEK")) // one edit in three letters: 0.67
        assertEquals(2.0 / 3, scanSimilarity("sek", "ser"), 1e-9)
        assertEquals("mąka", snap("WAKA")) // M read as W: half an edit in four
        assertNull(snap("klej")) // not olej: the first letter differs
        assertNull(snap("ab"))
    }

    @Test
    fun englishWords() {
        assertEquals("eggs", snap("EGGS"))
        assertEquals("butter", snap("Buter"))
        assertEquals("tomatoes", snap("tomatos"))
    }

    @Test
    fun emptyInputMatchesNothing() {
        assertNull(snap(""))
        assertNull(snap("  !? "))
        assertEquals(0.0, scanSimilarity("", "mleko"), 0.0)
        assertNull(ScanVocabulary(emptyList(), emptyList()).match("mleko"))
    }

    @Test
    fun wordsThatShouldNotSnap() {
        for (read in listOf("baterie AA", "prezent dla Ani", "Wkręty", "karma dla kota", "żarówka", "Mleko 3,2%", "ZAKUpy PL", "PL")) {
            assertNull(read, snap(read))
        }
    }

    @Test
    fun theShoppersOwnItemsWinWithTheirSpelling() {
        val own = ScanVocabulary(listOf("Masło orzechowe", "Jajka z wolnego wybiegu", "Klej"))
        assertEquals("Klej", snap("KLEJ", own))
        assertEquals("Masło orzechowe", snap("MASLO ORZECHOWE", own))
        assertEquals(true, own.match("klej")!!.ownItem)
        assertEquals("jajka", snap("JAKA", own))
    }

    @Test
    fun aFarReadingNearOnlyOneWordSnaps() {
        // The shopper's phone, 2026-12-13: below 0.72, but far ahead of every other word.
        val cases = listOf(
            Triple("COUER", "cukier", 0.75), // U read as O, K as U, the I lost: at 0.72 on its own
            Triple("EDUA", "cebula", 7.0 / 12), // C lost, B read as D, L lost
            Triple("yodynki", "rodzynki", 11.0 / 16), // R read as y, Z lost
        )
        for ((read, word, similarity) in cases) {
            val match = builtIn.match(read)!!
            assertEquals(read, word, match.word)
            assertEquals(read, similarity, match.similarity, 1e-9)
            assertTrue(read, match.similarity - match.runnerUp >= SNAP_MARGIN)
        }
        assertEquals(3.0 / 7, builtIn.match("EDUA")!!.runnerUp, 1e-9) // cukinia
        assertEquals(0.5, builtIn.match("yodynki")!!.runnerUp, 1e-9) // mandarynki
        assertTrue(builtIn.match("EDUA")!!.similarity < SNAP_SIMILARITY)
    }

    @Test
    fun brandsAndJunkStayUnknown() {
        for (read in listOf("Pampers", "Duracell", "prezent", "XYZQ", "XYZ", "zz", "ab", "Q", "notes")) {
            assertNull(read, snap(read))
        }
        // Pampers is 0.71 peppers, but papier is 0.64: too close to call.
        val pampers = builtIn.closest("Pampers")!!
        assertEquals("peppers", pampers.word)
        assertTrue(pampers.similarity - pampers.runnerUp < SNAP_MARGIN)
        // XYZ is ahead of everything else, but no nearer to ryż than junk ever is.
        assertEquals(0.5, builtIn.closest("XYZ")!!.similarity, 1e-9)
    }

    @Test
    fun aCloseRunnerUpStopsAFarSnap() {
        // EDUA is 0.58 cebula either way; cebulka at 0.5 is too close behind it, cola at 0.38 is not.
        assertEquals("cebula", ScanVocabulary(emptyList(), listOf("cebula", "cola")).match("EDUA")?.word)
        assertNull(ScanVocabulary(emptyList(), listOf("cebula", "cebulka")).match("EDUA"))
        assertEquals(0.5, ScanVocabulary(emptyList(), listOf("cebula", "cebulka")).closest("EDUA")!!.runnerUp, 1e-9)
        // A word too short to be taken still counts against the one that is: "baterie AA" is not batteries.
        assertEquals(0.778, builtIn.closest("baterie AA")!!.runnerUp, 1e-3)
        assertNull(snap("baterie AA"))
    }

    @Test
    fun aFarSnapShowsWhatWasRead() {
        val items = listOf(ScannedItem("COUER", 1), ScannedItem("EDUA", 2), ScannedItem("yodynki", 1), ScannedItem("Pampers", 1))
        assertEquals(
            listOf(
                ScanCandidate(ScannedItem("CUKIER", 1), ScanCheck.Snapped("COUER")),
                ScanCandidate(ScannedItem("CEBULA", 2), ScanCheck.Snapped("EDUA")),
                ScanCandidate(ScannedItem("rodzynki", 1), ScanCheck.Snapped("yodynki")),
                ScanCandidate(ScannedItem("Pampers", 1), ScanCheck.Unsure),
            ),
            checkScannedItems(items, builtIn),
        )
    }

    @Test
    fun aTieSnapsToNeither() {
        assertNull(ScanVocabulary(emptyList(), listOf("kawa", "kasa")).match("kaxa"))
    }

    @Test
    fun headings() {
        for (first in listOf(true, false)) {
            assertTrue(looksLikeHeading("ZAKUpy PL", builtIn, first))
            assertTrue(looksLikeHeading("Lista zakupów", builtIn, first))
            assertTrue(looksLikeHeading("Shopping list", builtIn, first))
            assertFalse(looksLikeHeading("lody", builtIn, first))
            assertFalse(looksLikeHeading("Zupa", builtIn, first))
            assertFalse(looksLikeHeading("", builtIn, first))
        }
        assertTrue(looksLikeHeading("ZAUY PL", builtIn, firstLine = true))
        assertFalse(looksLikeHeading("ZAUY PL", builtIn, firstLine = false))
    }

    @Test
    fun caseFollowsTheList() {
        assertEquals("CUKIER", inCaseOf("CuulER", "cukier"))
        assertEquals("MĄKA", inCaseOf("MAKA", "mąka"))
        assertEquals("Mąka", inCaseOf("Maka", "mąka"))
        assertEquals("rodzynki", inCaseOf("rodyni", "rodzynki"))
        assertEquals("CYTRYNY", tidyCase("CyTRYNY"))
        assertEquals("Mleko", tidyCase("Mleko"))
        assertEquals("mleko", tidyCase("mleko"))
        assertEquals("", tidyCase(""))
    }

    @Test
    fun checkingDropsTheHeadingSnapsFlagsAndMerges() {
        val items = listOf(
            ScannedItem("ZAKUpy PL", 1), ScannedItem("JAKA", 1), ScannedItem("Wkręty", 2), ScannedItem("JAJKA", 3), ScannedItem("CyTRYNY", 1),
        )
        assertEquals(
            listOf(
                ScanCandidate(ScannedItem("JAJKA", 3), ScanCheck.Snapped("JAKA")),
                ScanCandidate(ScannedItem("Wkręty", 2), ScanCheck.Unsure),
                ScanCandidate(ScannedItem("CYTRYNY", 1), ScanCheck.Known), // only the case was off
            ),
            checkScannedItems(items, builtIn),
        )
        // Further down only a nearly exact heading word is dropped; a loose one stays, marked unsure.
        assertEquals(listOf("mleko"), checkScannedItems(listOf(ScannedItem("mleko", 1), ScannedItem("ZAKUpy PL", 1)), builtIn).map { it.item.name })
        assertEquals(ScanCheck.Unsure, checkScannedItems(listOf(ScannedItem("mleko", 1), ScannedItem("ZAUY PL", 1)), builtIn)[1].check)
        assertEquals(emptyList<ScanCandidate>(), checkScannedItems(emptyList(), builtIn))
    }

    /**
     * Picks [SNAP_SIMILARITY], [SNAP_FLOOR] and [SNAP_MARGIN]: every reading ML Kit made of the fixtures on the emulator,
     * plus the shopper's phone readings of real whiteboards (2026-12-13), each with the word meant (null: must not snap).
     */
    private val labelled: List<Pair<String, String?>> = listOf(
        // tests/fixtures/marker-board.jpg, as photographed, with contrast, and sharpened
        "rodeynki" to "rodzynki", "WAKA" to "mąka", "OLEJ" to "olej", "JAJKA" to "jajka", "wASŁO" to "masło",
        "cUKIER" to "cukier", "CTRY NY" to "cytryny", "POMTDORY" to "pomidory", "CEBULA" to "cebula",
        "ro deynki" to "rodzynki", "WASŁO" to "masło", "CukIER" to "cukier", "CUkIER" to "cukier", "CTRYNY" to "cytryny",
        "POMEDORY" to "pomidory", "cUkIER" to "cukier", "CATRY NY" to "cytryny",
        // tests/fixtures/whiteboard-list.jpg
        "MAKA" to "mąka", "MASŁO" to "masło", "CUKIER" to "cukier", "CYTRYNY" to "cytryny", "POMIDORY" to "pomidory",
        // the shopper's phone
        "rodyni" to "rodzynki", "OLE J" to "olej", "JAKA" to "jajka", "CuulER" to "cukier", "CyTRYNY" to "cytryny",
        "CEDULA" to "cebula", "COUER" to "cukier", "EDUA" to "cebula", "yodynki" to "rodzynki",
        // headings, brands, junk and items the dictionary doesn't have
        "ZAKUPY PL" to null, "ZAUY PL" to null, "ZAKUpy PL" to null, "baterie AA" to null, "prezent" to null,
        "Wkręty" to null, "klej" to null, "kot" to null, "żarówka" to null, "Mleko 3,2%" to null, "karma dla kota" to null,
        "SEK" to null, "notes" to null, "kwiaty" to null, "zapałki" to null, "BATERIE AA" to null, "Pampers" to null,
        "Duracell" to null, "XYZQ" to null, "XYZ" to null, "zz" to null, "ab" to null,
    )

    /** What [ScanVocabulary.match] does, with the floor and margin as given. */
    private fun snapsAt(read: String, floor: Double, margin: Double): VocabularyMatch? = builtIn.closest(read)?.takeIf {
        it.similarity >= SNAP_SIMILARITY ||
            (it.similarity >= floor && it.similarity - it.runnerUp >= margin && foldForMatch(it.word).length >= foldForMatch(read).length)
    }

    private fun score(snap: (String) -> VocabularyMatch?): Triple<Double, Double, Int> {
        var snapped = 0
        var right = 0
        val meant = labelled.count { it.second != null }
        for ((read, word) in labelled) {
            val match = snap(read) ?: continue
            snapped++
            if (match.word == word) right++
        }
        return Triple(if (snapped == 0) 1.0 else right.toDouble() / snapped, right.toDouble() / meant, snapped)
    }

    @Test
    fun theRuleIsPreciseAndCatchesTheMisreadings() {
        for (floor in listOf(0.5, SNAP_FLOOR, 0.6, 0.65)) {
            for (margin in listOf(0.1, 0.12, SNAP_MARGIN, 0.16, 0.2)) {
                val (precision, recall, snapped) = score { snapsAt(it, floor, margin) }
                println("floor %.2f margin %.2f: %d snapped, precision %.2f, recall %.2f".format(floor, margin, snapped, precision, recall))
            }
        }
        for ((read, word) in labelled) assertEquals(read, word, builtIn.match(read)?.word)
        val (precision, recall) = score { builtIn.match(it) }
        assertEquals(1.0, precision, 0.0)
        assertEquals(1.0, recall, 0.0)
    }
}
