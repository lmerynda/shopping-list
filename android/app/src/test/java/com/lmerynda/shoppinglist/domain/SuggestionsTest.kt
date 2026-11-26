package com.lmerynda.shoppinglist.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionsTest {
    private val here = "list-here"
    private val other = "list-other"

    private fun row(listId: String, name: String, updatedAt: String = "2026-11-25T10:00:00.000Z") =
        HistoryRow(listId, name, normalizeItemName(name), updatedAt)

    @Test
    fun emptyQueryWithNoHistoryIsTheFirstEightCatalogNamesAlphabetically() {
        assertEquals(CATALOG_NAMES.sorted().take(8), rankSuggestions("", here, emptyList()).map { it.name })
        assertTrue(rankSuggestions("", here, emptyList()).all { it.source == SuggestionSource.CATALOG })
    }

    @Test
    fun capsAtEight() {
        val rows = (1..20).map { row(other, "Thing $it") }
        assertEquals(SUGGESTION_LIMIT, rankSuggestions("", here, rows).size)
        assertEquals(SUGGESTION_LIMIT, rankSuggestions("thing", here, rows).size)
    }

    @Test
    fun prefixFilterAndNoMatch() {
        assertEquals(listOf("Ice cream"), rankSuggestions("ice", here, emptyList()).map { it.name })
        assertEquals(emptyList<String>(), rankSuggestions("zzz", here, emptyList()).map { it.name })
        // Prefix of the whole name only, not of a later word.
        assertEquals(emptyList<String>(), rankSuggestions("cream", here, emptyList()).filter { it.name == "Ice cream" })
    }

    @Test
    fun queryIsNormalized() {
        assertEquals("Milk", rankSuggestions("  MILK ", here, emptyList()).first().name)
    }

    @Test
    fun exactMatchBeatsPrefixEvenFromAWeakerSource() {
        // "milk" exact (catalog: 100 + 8 + 80 + 500) beats "milkshake" used in another list (user: 300 + 8 + recency + 80).
        val result = rankSuggestions("milk", here, listOf(row(other, "Milkshake")))
        assertEquals(listOf("Milk", "Milkshake"), result.map { it.name })
    }

    @Test
    fun sourcesRankUserThenListThenCatalog() {
        val rows = listOf(row(here, "Carrot cake"), row(other, "Carrot soup"))
        val result = rankSuggestions("carrot", here, rows)
        assertEquals(listOf("Carrot soup", "Carrot cake", "Carrots"), result.map { it.name })
        assertEquals(listOf(SuggestionSource.USER, SuggestionSource.LIST, SuggestionSource.CATALOG), result.map { it.source })
    }

    @Test
    fun aNameInTheCurrentListIsAListCandidateAndBeatsItsCatalogEntry() {
        val result = rankSuggestions("bananas", here, listOf(row(here, "bananas"), row(other, "Bananas", "2026-11-26T00:00:00.000Z")))
        assertEquals(1, result.size)
        assertEquals(SuggestionSource.LIST, result[0].source)
        assertEquals("Bananas", result[0].name) // most recently updated row's spelling
    }

    @Test
    fun useCountAddsEightPerRow() {
        val rows = listOf(row(other, "Apple pie"), row(other, "Apple tart"), row(here, "apple tart"), row(other, "Apple TART"))
        // Apple tart is a list candidate (200 + 3*8) and Apple pie a user one (300 + 8): user still wins.
        assertEquals(listOf("Apple pie", "Apple tart", "Apples"), rankSuggestions("apple", here, rows).map { it.name })
    }

    @Test
    fun recencyBreaksTiesBetweenEqualCandidates() {
        val rows = listOf(row(other, "Zucchini", "2026-11-25T10:00:00.000Z"), row(other, "Zest", "2020-01-01T00:00:00.000Z"))
        assertEquals(listOf("Zucchini", "Zest"), rankSuggestions("z", here, rows).map { it.name })
    }

    @Test
    fun equalScoresSortByName() {
        val t = "2026-11-25T10:00:00.000Z"
        assertEquals(listOf("Bb", "Bc"), rankSuggestions("b", here, listOf(row(other, "Bc", t), row(other, "Bb", t))).take(2).map { it.name })
    }

    @Test
    fun nonAsciiNamesAndQueries() {
        val rows = listOf(row(other, "Jabłka"), row(other, "Żółty ser"))
        assertEquals(listOf("Jabłka"), rankSuggestions("JABŁ", here, rows).map { it.name })
        assertEquals(listOf("Żółty ser"), rankSuggestions("żó", here, rows).map { it.name })
        assertEquals("Jabłka", rankSuggestions("jabłka", here, rows).first().name)
    }

    @Test
    fun badTimestampCountsAsNoRecency() {
        val result = rankSuggestions("q", here, listOf(row(other, "Quinoa", "not a date")))
        assertEquals(listOf("Quinoa"), result.map { it.name })
    }
}
