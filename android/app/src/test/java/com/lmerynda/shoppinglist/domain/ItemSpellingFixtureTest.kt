package com.lmerynda.shoppinglist.domain

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The spelling the server and PWA use (src/lib/itemSpelling.ts) is the source; this port must give the same answers.
 * The fixture is generated from the TypeScript by android/tools/gen-name-fixture.mjs: regenerate it after changing
 * the TypeScript, then make this port agree.
 */
class ItemSpellingFixtureTest {
    private val fixture: JSONObject =
        JSONObject(checkNotNull(javaClass.classLoader!!.getResource("spelling-fixture.json")).readText(Charsets.UTF_8))

    @Test
    fun theWordListIsTheTypeScriptOne() {
        val words = fixture.getJSONArray("words")
        assertEquals((0 until words.length()).map { words.getString(it) }, GROCERY_WORDS)
    }

    @Test
    fun everyNameIsSpelledAsTheTypeScriptSpellsIt() {
        val cases = fixture.getJSONArray("spelled")
        assertEquals(true, cases.length() > 2000)
        val mismatches = (0 until cases.length()).map { cases.getJSONArray(it) }
            .filter { spellItemName(it.getString(0)) != it.getString(1) }
            .map { "${it.getString(0)} → ${spellItemName(it.getString(0))}, TypeScript ${it.getString(1)}" }
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun theDictionaryIsRespelledAsTheTypeScriptRespellsIt() {
        val dictionary = fixture.getJSONObject("dictionary")
        assertEquals(entries(dictionary.getJSONArray("output")), respellDictionary(entries(dictionary.getJSONArray("input"))))
    }

    @Test
    fun everyNameFoldsForSuggestionsAsTheTypeScriptFoldsIt() {
        val cases = fixture.getJSONArray("suggestionFolds")
        assertEquals(true, cases.length() > 500)
        val mismatches = (0 until cases.length()).map { cases.getJSONArray(it) }
            .filter { foldForSuggestion(it.getString(0)) != it.getString(1) }
            .map { "${it.getString(0)} → ${foldForSuggestion(it.getString(0))}, TypeScript ${it.getString(1)}" }
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun everyQueryMatchesTheSuggestionsTheTypeScriptMatches() {
        val cases = fixture.getJSONArray("suggestionMatches")
        assertEquals(true, cases.length() > 500)
        val mismatches = (0 until cases.length()).map { cases.getJSONArray(it) }
            .filter { suggestionMatches(it.getString(0), it.getString(1)) != it.getBoolean(2) }
            .map { "\"${it.getString(0)}\" vs ${it.getString(1)}: TypeScript ${it.getBoolean(2)}" }
        assertEquals(emptyList<String>(), mismatches)
    }

    private fun entries(array: JSONArray): List<DictionaryEntry> = (0 until array.length()).map {
        val entry = array.getJSONObject(it)
        DictionaryEntry(entry.getString("name"), entry.getString("normalizedName"), entry.getInt("useCount"), entry.getString("lastUsedAt"))
    }
}
