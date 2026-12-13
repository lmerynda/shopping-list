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
                ScanCandidate(ScannedItem("CYTRYNY", 1), ScanCheck.Snapped("CyTRYNY")),
            ),
            checkScannedItems(items, builtIn),
        )
        // Further down only a nearly exact heading word is dropped; a loose one stays, marked unsure.
        assertEquals(listOf("mleko"), checkScannedItems(listOf(ScannedItem("mleko", 1), ScannedItem("ZAKUpy PL", 1)), builtIn).map { it.item.name })
        assertEquals(ScanCheck.Unsure, checkScannedItems(listOf(ScannedItem("mleko", 1), ScannedItem("ZAUY PL", 1)), builtIn)[1].check)
        assertEquals(emptyList<ScanCandidate>(), checkScannedItems(emptyList(), builtIn))
    }

    /**
     * Picks [SNAP_SIMILARITY]: every reading ML Kit made of the fixtures on the emulator, plus the shopper's phone
     * reading of a real whiteboard (2026-12-13), each with the word meant (null: must not snap).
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
        "CEDULA" to "cebula",
        // headings and items the dictionary doesn't have
        "ZAKUPY PL" to null, "ZAUY PL" to null, "ZAKUpy PL" to null, "baterie AA" to null, "prezent" to null,
        "Wkręty" to null, "klej" to null, "kot" to null, "żarówka" to null, "Mleko 3,2%" to null, "karma dla kota" to null,
        "SEK" to null, "notes" to null, "kwiaty" to null, "zapałki" to null, "BATERIE AA" to null,
    )

    private fun score(threshold: Double): Triple<Double, Double, Int> {
        var snapped = 0
        var right = 0
        val meant = labelled.count { it.second != null }
        for ((read, word) in labelled) {
            val match = builtIn.closest(read)?.takeIf { it.similarity >= threshold } ?: continue
            snapped++
            if (match.word == word) right++
        }
        return Triple(if (snapped == 0) 1.0 else right.toDouble() / snapped, right.toDouble() / meant, snapped)
    }

    @Test
    fun theThresholdIsPreciseAndCatchesTheMisreadings() {
        for (threshold in listOf(0.6, 0.65, 0.7, SNAP_SIMILARITY, 0.75, 0.8, 0.85, 0.9)) {
            val (precision, recall, snapped) = score(threshold)
            println("threshold %.2f: %d snapped, precision %.2f, recall %.2f".format(threshold, snapped, precision, recall))
        }
        val (precision, recall) = score(SNAP_SIMILARITY)
        assertEquals(1.0, precision, 0.0)
        assertEquals(1.0, recall, 0.0)
    }
}
