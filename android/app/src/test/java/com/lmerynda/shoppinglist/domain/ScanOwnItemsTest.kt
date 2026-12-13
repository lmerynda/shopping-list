package com.lmerynda.shoppinglist.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A shopper's own items, about a hundred as a real account holds (the user: "we mostly work with 100 max positions"),
 * spelled as they type them: "Maka" without its ogonek, a few multi-word and English names.
 */
val SHOPPER_ITEMS: List<String> = """
    Maka|Olej|Jajka|Cytryny|Cukier|Cebula|Rodzynki|Masło|Mleko|Chleb|Bułki|Ser żółty|Twaróg|Jogurt naturalny|Śmietana 18%|
    Kefir|Maślanka|Serek wiejski|Mozzarella|Parmezan|Szynka|Kiełbasa|Parówki|Boczek|Kurczak|Filet z indyka|Mielone|Łosoś|
    Tuńczyk|Pomidory|Ogórki|Papryka|Sałata|Marchew|Ziemniaki|Czosnek|Pietruszka|Koperek|Szczypiorek|Pieczarki|Brokuł|
    Kalafior|Cukinia|Dynia|Kapusta|Jabłka|Banany|Gruszki|Pomarańcze|Mandarynki|Winogrona|Truskawki|Borówki|Awokado|
    Limonki|Ryż|Makaron|Kasza gryczana|Płatki owsiane|Musli|Drożdże|Proszek do pieczenia|Cukier puder|Sól|Pieprz|Oliwa|
    Ocet|Miód|Dżem|Ketchup|Musztarda|Majonez|Kawa|Herbata|Kakao|Czekolada|Ciastka|Chipsy|Orzechy|Migdały|Woda|
    Sok pomarańczowy|Piwo|Wino|Papier toaletowy|Ręczniki papierowe|Chusteczki|Mydło|Szampon|Pasta do zębów|
    Płyn do naczyń|Proszek do prania|Gąbki|Worki na śmieci|Folia aluminiowa|Lody|Pizza|Pierogi|Oat milk|Peanut butter
""".trim().split("|").map { it.trim() }

/** Two-stage matching (own items first, then the dictionary) on the shopper's own list; see [ScanVocabulary]. */
class ScanOwnItemsTest {
    private val shopper = ScanVocabulary(SHOPPER_ITEMS)
    private val builtIn = ScanVocabulary(emptyList())

    @Test
    fun ownItemsAreTheDictionaryAndEveryNameOnTheSyncedLists() {
        // Maka was added on this phone; Cebula and Rodzynki came in by sync (the PWA, another member), so they are on
        // the lists but not in the device's dictionary.
        val dictionary = listOf(DictionaryEntry("Maka", "maka", 3, "2026-12-10T10:00:00Z"))
        val onLists = listOf(
            HistoryRow("a", "cebula", "cebula", "2026-12-01T10:00:00Z"),
            HistoryRow("b", "Cebula", "cebula", "2026-12-12T10:00:00Z"),
            HistoryRow("a", "Rodzynki", "rodzynki", "2026-12-02T10:00:00Z"),
            HistoryRow("a", "mąka", "mąka", "2026-12-13T10:00:00Z"),
        )
        val own = scanOwnItems(dictionary, onLists)
        assertEquals(listOf("Maka", "mąka", "Cebula", "Rodzynki", "cebula"), own)
        val vocabulary = ScanVocabulary(own)
        assertEquals("Maka", vocabulary.match("MAKA")?.word) // the dictionary's spelling
        assertEquals("Cebula", vocabulary.match("EDUA")?.word) // the newest spelling on a list
        assertEquals("Rodzynki", vocabulary.match("yodynki")?.word)
        assertTrue(vocabulary.match("yodynki")!!.ownItem)
        assertEquals(emptyList<String>(), scanOwnItems(emptyList(), emptyList()))
    }

    @Test
    fun theListIsAHundredDistinctItems() {
        assertEquals(100, SHOPPER_ITEMS.size)
        assertEquals(100, SHOPPER_ITEMS.map { foldForMatch(it) }.toSet().size)
    }

    @Test
    fun thePhoneReadingSnapsToTheShoppersOwnItems() {
        // A real board, 2026-12-13: RODZYNKI, MĄKA, OLEJ, JAJKA 2x, MASŁO (not read at all), CUKIER, CYTRYNY, CEBULA.
        // read, own item, similarity, runner-up among own items
        val cases = listOf(
            listOf("yodynki", "Rodzynki", 11.0 / 16, 0.5), // Mandarynki
            listOf("MAKA", "Maka", 1.0, 4.0 / 7), // Makaron
            listOf("OLE J", "Olej", 1.0, 0.5), // Oliwa
            listOf("JAKA", "Jajka", 0.8, 4.0 / 6), // Jabłka
            listOf("COUER", "Cukier", 0.75, 5.0 / 11), // Cukier puder
            listOf("CyTRYSY", "Cytryny", 6.0 / 7, 0.5), // Chipsy
            listOf("EDUA", "Cebula", 7.0 / 12, 3.0 / 7), // Cukinia
        )
        for ((read, item, similarity, runnerUp) in cases) {
            val match = shopper.match(read as String)!!
            assertEquals(read, item, match.word)
            assertTrue(read, match.ownItem)
            assertEquals(read, similarity as Double, match.similarity, 1e-9)
            assertEquals(read, runnerUp as Double, match.runnerUp, 1e-9)
        }
        val items = listOf("yodynki", "MAKA", "OLE J", "JAKA", "COUER", "CyTRYSY", "EDUA").map { ScannedItem(it, if (it == "JAKA") 2 else 1) }
        assertEquals(
            listOf(
                ScanCandidate(ScannedItem("Rodzynki", 1), ScanCheck.Snapped("yodynki")),
                ScanCandidate(ScannedItem("Mąka", 1), ScanCheck.Snapped("MAKA")),
                ScanCandidate(ScannedItem("Olej", 1), ScanCheck.Snapped("OLE J")),
                ScanCandidate(ScannedItem("Jajka", 2), ScanCheck.Snapped("JAKA")),
                ScanCandidate(ScannedItem("Cukier", 1), ScanCheck.Snapped("COUER")),
                ScanCandidate(ScannedItem("Cytryny", 1), ScanCheck.Snapped("CyTRYSY")),
                ScanCandidate(ScannedItem("Cebula", 1), ScanCheck.Snapped("EDUA")),
            ),
            checkScannedItems(items, shopper),
        )
    }

    @Test
    fun withoutOwnItemsTheDictionaryStillCorrectsThem() {
        val items = listOf("yodynki", "MAKA", "OLE J", "JAKA", "COUER", "CyTRYSY", "EDUA").map { ScannedItem(it, 1) }
        assertEquals(
            listOf("rodzynki", "MĄKA", "OLEJ", "JAJKA", "CUKIER", "CYTRYNY", "CEBULA"),
            checkScannedItems(items, builtIn).map { it.item.name },
        )
        assertTrue(checkScannedItems(items, builtIn).all { it.check is ScanCheck.Snapped })
        // Own items that don't come near a reading leave it to the dictionary.
        assertEquals("cebula", ScanVocabulary(listOf("Pampers", "Wkręty")).match("EDUA")?.word)
    }

    @Test
    fun brandsAndJunkStayUnknown() {
        for (read in listOf(
            "Pampers", "Duracell", "prezent", "XYZQ", "XYZ", "zz", "ab", "Q", "notes", "Wkręty", "żarówka",
            "baterie AA", "karma dla kota", "Mleko 3,2%", "leki", "Pepsi", "apteka", "świeczki", "kubek", "pies", "Whiskas",
        )) {
            assertNull(read, shopper.match(read))
        }
        // Junk sits at 0.5 against own items too, however far ahead of the next own item.
        assertEquals(0.5, ScanVocabulary(SHOPPER_ITEMS, emptyList()).closest("XYZ")!!.similarity, 1e-9) // Ryż, runner-up 0.25
        assertEquals(0.5, ScanVocabulary(SHOPPER_ITEMS, emptyList()).closest("Pampers")!!.similarity, 1e-9) // Pomidory
    }

    @Test
    fun aNearExactDictionaryWordBeatsALooseOwnItem() {
        // The board says MLEKO; the shopper buys Mleczko (0.71, and alone among their items), not Mleko.
        val mleczko = SHOPPER_ITEMS.map { if (it == "Mleko") "Mleczko" else it }
        assertEquals("Mleczko", ScanVocabulary(mleczko, emptyList()).match("MLEKO")?.word)
        val match = ScanVocabulary(mleczko).match("MLEKO")!!
        assertEquals("mleko", match.word)
        assertFalse(match.ownItem)
        assertEquals(ScanCheck.Known, checkScannedItems(listOf(ScannedItem("MLEKO", 1)), ScanVocabulary(mleczko)).single().check)
        // Closer, even when the own item is sure: "jajko" is 0.9 Jajka and 1.0 jajko.
        assertEquals("jajko", shopper.match("jajko")?.word)
        // The user's example: only Masło among their items, and MLEKO on the board.
        assertEquals("mleko", ScanVocabulary(listOf("Masło")).match("MLEKO")?.word)
        // A tie goes to the own item, in its spelling.
        assertEquals("Masło", shopper.match("MASŁO")?.word)
        assertEquals("Maka", shopper.match("mąka")?.word)
    }

    @Test
    fun twoNearTiedOwnItemsDontSnap() {
        // EDUA: Cebula 0.58, Cebulka 0.5, 0.08 apart.
        assertNull(ScanVocabulary(SHOPPER_ITEMS + "Cebulka").match("EDUA"))
        assertNull(ScanVocabulary(listOf("Kawa", "Kasa")).match("kaxa"))
        assertNull(ScanVocabulary(listOf("Kawa", "Kasa"), emptyList()).match("kaxa"))
    }

    @Test
    fun aWordInNeitherListNearOnlyOneOwnItemSnapsToIt() {
        // The price of taking the runner-up among own items: these were unknown against the dictionary, and with own
        // items first they snap, shown as "Read as ..." so the shopper sees it.
        for ((read, item) in listOf("klej" to "Olej", "Lego" to "Mleko")) {
            assertNull(read, builtIn.match(read))
            assertEquals(read, item, shopper.match(read)?.word)
        }
        assertEquals(ScanCheck.Snapped("klej"), checkScannedItems(listOf(ScannedItem("klej", 1)), shopper).single().check)
    }

    /**
     * Picks the own-item stage's floor and margin: every labelled reading (ScanVocabularyTest's fixtures and phone
     * readings) against [SHOPPER_ITEMS], each with the own item meant, and readings of things the shopper doesn't buy.
     */
    private val labelled: List<Pair<String, String?>> = listOf(
        "rodeynki" to "Rodzynki", "WAKA" to "Maka", "OLEJ" to "Olej", "JAJKA" to "Jajka", "wASŁO" to "Masło",
        "cUKIER" to "Cukier", "CTRY NY" to "Cytryny", "POMTDORY" to "Pomidory", "CEBULA" to "Cebula", "ro deynki" to "Rodzynki",
        "WASŁO" to "Masło", "CukIER" to "Cukier", "CTRYNY" to "Cytryny", "POMEDORY" to "Pomidory", "CATRY NY" to "Cytryny",
        "MAKA" to "Maka", "MASŁO" to "Masło", "CYTRYNY" to "Cytryny", "POMIDORY" to "Pomidory", "rodyni" to "Rodzynki",
        "OLE J" to "Olej", "JAKA" to "Jajka", "CuulER" to "Cukier", "CyTRYNY" to "Cytryny", "CEDULA" to "Cebula",
        "COUER" to "Cukier", "EDUA" to "Cebula", "yodynki" to "Rodzynki", "CyTRYSY" to "Cytryny",
        "ZAKUPY PL" to null, "ZAUY PL" to null, "baterie AA" to null, "prezent" to null, "Wkręty" to null, "kot" to null,
        "żarówka" to null, "karma" to null, "Mleko 3,2%" to null, "karma dla kota" to null, "SEK" to null, "notes" to null,
        "kwiaty" to null, "zapałki" to null, "Pampers" to null, "Duracell" to null, "XYZQ" to null, "XYZ" to null, "zz" to null,
        "ab" to null, "leki" to null, "Pepsi" to null, "apteka" to null, "świeczki" to null, "kubek" to null, "pies" to null,
        "Whiskas" to null, "Ariel" to null, "Nivea" to null, "telefon" to null, "rachunek" to null,
        "klucze" to null, "pieluchy" to null, "długopis" to null, "Domestos" to null, "ibuprom" to null,
    )

    @Test
    fun theOwnStageRuleIsPreciseAndCatchesTheMisreadings() {
        val ownOnly = ScanVocabulary(SHOPPER_ITEMS, emptyList())
        fun snapsAt(read: String, floor: Double, margin: Double) = ownOnly.closest(read)?.takeIf {
            it.similarity >= SNAP_SIMILARITY ||
                (it.similarity >= floor && it.similarity - it.runnerUp >= margin && foldForMatch(it.word).length >= foldForMatch(read).length)
        }
        val meant = labelled.count { it.second != null }
        for (floor in listOf(0.45, 0.5, 0.52, SNAP_FLOOR, 0.6)) {
            for (margin in listOf(0.06, 0.08, 0.1, 0.12, SNAP_MARGIN, 0.16, 0.2)) {
                val snapped = labelled.mapNotNull { (read, word) -> snapsAt(read, floor, margin)?.let { it.word == word } }
                println("own stage, floor %.2f margin %.2f: %d snapped, %d wrong, recall %.2f".format(
                    floor, margin, snapped.size, snapped.count { !it }, snapped.count { it }.toDouble() / meant,
                ))
            }
        }
        for ((read, word) in labelled) assertEquals(read, word, shopper.match(read)?.word)
    }

    @Test
    fun ownItemsWithStrippedPolishLettersOrASwapComeBackInTheDictionarysSpelling() {
        // The shopper's own items on 2026-12-13 held "Maka" and "Cukeir"; the review showed them as typed.
        val own = ScanVocabulary(listOf("Rodzynki", "Maka", "Olej", "Jajka", "Cukeir", "Cytryny", "Cebula", "Ser", "Seler", "kasza", "kawa", "Kawior"))
        val read = listOf("rodynki", "MAKA", "OLEJ", "JAKA", "CuuER", "CyTRYSY", "CEDUCA", "SER", "SELER", "KASZA", "kawa", "KAWIOR")
        val items = checkScannedItems(read.map { ScannedItem(it, 1) }, own)
        assertEquals(
            listOf("Rodzynki", "Mąka", "Olej", "Jajka", "Cukier", "Cytryny", "Cebula", "Ser", "Seler", "kasza", "kawa", "Kawior"),
            items.map { it.item.name },
        )
        // Spelled while snapping to the own item, so the review says what the phone saw.
        assertEquals(ScanCheck.Snapped("MAKA"), items[1].check)
        assertEquals(ScanCheck.Snapped("CuuER"), items[4].check)
    }

    @Test
    fun readAsShowsOnlyWhenTheReadingDiffersBeyondCase() {
        val own = ScanVocabulary(listOf("Olej", "Maka", "mleko"))
        val items = checkScannedItems(listOf("OLEJ", "MAKA", "Mleko", "OLE J", "cukier", "CUKIER", "ŚMIETANA", "SMIETANA").map { ScannedItem(it, 1) }, own)
        assertEquals(
            listOf(
                ScanCandidate(ScannedItem("Olej", 1), ScanCheck.Known),
                ScanCandidate(ScannedItem("Mąka", 1), ScanCheck.Snapped("MAKA")), // a Polish letter is more than case
                ScanCandidate(ScannedItem("mleko", 1), ScanCheck.Known),
                // "OLE J" merges into Olej, which came first as Known.
                ScanCandidate(ScannedItem("cukier", 1), ScanCheck.Known), // CUKIER merges into it
                ScanCandidate(ScannedItem("ŚMIETANA", 1), ScanCheck.Known),
            ),
            items,
        )
        assertEquals(
            ScanCheck.Snapped("SMIETANA"),
            checkScannedItems(listOf(ScannedItem("SMIETANA", 1)), own).single().check,
        )
    }

    @Test
    fun oneItemInTwoSpellingsCountsOnceSoItDoesntTieWithItself() {
        // After the device's dictionary is respelled, own items hold "Cukier" and "Mąka" from it and "Cukeir" and
        // "Maka" still on a synced list: a far "CuuER" must still snap.
        val own = ScanVocabulary(listOf("Cukier", "Mąka", "Seler", "Cukeir", "Maka", "Rodzynki"))
        val items = checkScannedItems(listOf("CuuER", "MAKA", "rodunki").map { ScannedItem(it, 1) }, own)
        assertEquals(listOf("Cukier", "Mąka", "Rodzynki"), items.map { it.item.name })
        assertEquals(listOf("CuuER", "MAKA", "rodunki"), items.map { (it.check as ScanCheck.Snapped).read })
    }
}
