package com.lmerynda.shoppinglist.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ItemSpellingTest {
    @Test
    fun wordsWrittenWithoutPolishLettersTakeTheirPolishSpellingInTheirOwnCase() {
        assertEquals("Mąka", spellItemName("Maka"))
        assertEquals("MĄKA", spellItemName("MAKA"))
        assertEquals("mąka", spellItemName("maka"))
        assertEquals("MASŁO", spellItemName("MASLO"))
        assertEquals("maślanka", spellItemName("maslanka"))
        assertEquals("Sól", spellItemName("Sol"))
        assertEquals("ŻELATYNA", spellItemName("ZELATYNA"))
        assertEquals("Śmietana", spellItemName("Smietana"))
    }

    @Test
    fun aSwapOfNeighbouringLettersIsFixed() {
        assertEquals("Cukier", spellItemName("Cukeir"))
        assertEquals("MLEKO", spellItemName("MLEOK"))
        assertEquals("Pomidory", spellItemName("Pomidroy"))
        // A swap and missing Polish letters together.
        assertEquals("Masło", spellItemName("Maslo"))
        assertEquals("Masło", spellItemName("Malso"))
    }

    @Test
    fun aNameAlreadySpelledSoIsLeftAsWrittenCaseIncluded() {
        for (name in listOf("Mąka", "mLEKO", "CUKIER", "Masło", "Ser", "Seler", "kasza", "kawa", "pasta")) {
            assertEquals(name, spellItemName(name))
        }
    }

    @Test
    fun distinctRealWordsNeverMerge() {
        // One or two changed, lost or added letters is how Polish inflects: these are words of their own.
        for (name in listOf("Seler", "Ser", "kasze", "ryby", "serki", "Mleczko", "Kawior", "Cebulka", "jabłek", "ogórka", "Banany")) {
            assertEquals(name, spellItemName(name))
        }
    }

    @Test
    fun shortWordsDigitsAndUnknownNamesStayAsWritten() {
        assertEquals("Sre", spellItemName("Sre")) // three letters: a swap is two of them
        assertEquals("BATERIE AA", spellItemName("BATERIE AA"))
        assertEquals("Pampers 4", spellItemName("Pampers 4"))
        assertEquals("2x", spellItemName("2x"))
        assertEquals("", spellItemName(""))
        assertEquals("   ", spellItemName("   "))
        assertEquals("Mąka, cukier", spellItemName("Mąka, cukier")) // punctuation kept: "Mąka," is not a plain word
    }

    @Test
    fun eachWordOfALongerNameIsSpelledAndTheSpacingKept() {
        assertEquals("MASŁO  ROSLINNE", spellItemName("MASLO  ROSLINNE"))
        assertEquals("Mąka tortowa", spellItemName("Maka tortowa"))
        assertEquals("ser żółty", spellItemName("ser żółty"))
    }

    @Test
    fun aSwapThatFitsTwoWordsTakesNeither() {
        assertEquals("abdc", ItemSpelling(listOf("abdc")).spell("abcd"))
        // "abcd" is one swap from "abdc" (c, d) and from "bacd" (a, b).
        assertEquals("abcd", ItemSpelling(listOf("abdc", "bacd")).spell("abcd"))
    }

    @Test
    fun twoDictionaryWordsThatFoldAlikeAreNeitherTaken() {
        val spelling = ItemSpelling(listOf("łaska", "laska"))
        assertEquals("Laska", spelling.spell("Laska"))
        assertEquals("ŁASKA", ItemSpelling(listOf("łaska")).spell("LASKA"))
    }

    @Test
    fun theDictionaryHoldsNoTwoWordsASwapOrPolishLettersApart() {
        // Evidence for the bar: within GROCERY_WORDS no word is another's swap or Polish-letter variant, so a fix
        // always has one target.
        val folded = GROCERY_WORDS.map { foldForMatch(it) }.toSet()
        val clashes = folded.flatMap { word ->
            word.indices.drop(1).filter { word[it] != word[it - 1] }
                .map { word.substring(0, it - 1) + word[it] + word[it - 1] + word.substring(it + 1) }
                .filter { it in folded }
                .map { "$word~$it" }
        }
        assertEquals(emptyList<String>(), clashes)
        val foldTwins = GROCERY_WORDS.groupBy { foldForMatch(it) }.filterValues { it.map(String::lowercase).distinct().size > 1 }
        assertEquals(emptyMap<String, List<String>>(), foldTwins)
    }

    @Test
    fun theDictionaryIsRespelledAndMergedKeepingTheHigherCountAndLatestUse() {
        val entries = listOf(
            DictionaryEntry("Maka", "maka", 3, "2026-12-01T10:00:00.000Z"),
            DictionaryEntry("Mąka", "mąka", 1, "2026-11-01T10:00:00.000Z"),
            DictionaryEntry("Cukeir", "cukeir", 2, "2026-12-10T10:00:00.000Z"),
            DictionaryEntry("MASLO", "maslo", 1, "2026-10-01T10:00:00.000Z"),
            DictionaryEntry("Masło", "masło", 4, "2026-12-11T10:00:00.000Z"),
            DictionaryEntry("Seler", "seler", 5, "2026-12-12T10:00:00.000Z"),
            DictionaryEntry("Ser", "ser", 6, "2026-12-12T11:00:00.000Z"),
        )
        val cleaned = respellDictionary(entries)
        assertEquals(
            listOf(
                DictionaryEntry("Mąka", "mąka", 3, "2026-12-01T10:00:00.000Z"),
                DictionaryEntry("Cukier", "cukier", 2, "2026-12-10T10:00:00.000Z"),
                DictionaryEntry("Masło", "masło", 4, "2026-12-11T10:00:00.000Z"),
                DictionaryEntry("Seler", "seler", 5, "2026-12-12T10:00:00.000Z"),
                DictionaryEntry("Ser", "ser", 6, "2026-12-12T11:00:00.000Z"),
            ),
            cleaned,
        )
        // Again: nothing changes.
        assertEquals(cleaned, respellDictionary(cleaned))
        assertEquals(emptyList<DictionaryEntry>(), respellDictionary(emptyList()))
    }
}
