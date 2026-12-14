package com.lmerynda.shoppinglist.domain

import java.text.Collator
import java.text.Normalizer
import java.time.Instant
import java.util.Locale

/** Port of `src/lib/itemCatalog.ts`. */
val CATALOG_NAMES: List<String> = listOf(
    "Apples", "Avocados", "Bananas", "Blueberries", "Bread", "Butter", "Carrots", "Cereal", "Cheese", "Chicken",
    "Coffee", "Cream", "Eggs", "Flour", "Garlic", "Ground beef", "Ice cream", "Lettuce", "Milk", "Onions",
    "Orange juice", "Pasta", "Peanut butter", "Potatoes", "Rice", "Salmon", "Soap", "Spinach", "Sugar", "Tea",
    "Toilet paper", "Tomatoes", "Trash bags", "Yogurt",
)

enum class SuggestionSource(val score: Int) { USER(300), LIST(200), CATALOG(100) }

data class Suggestion(val name: String, val normalizedName: String, val source: SuggestionSource)

/** One entry of the account's item dictionary (the server's `user_item_history`). */
data class DictionaryEntry(val name: String, val normalizedName: String, val useCount: Int, val lastUsedAt: String)

/** One non-deleted item row of a non-deleted list, as the suggestion ranking needs it. */
data class HistoryRow(val listId: String, val name: String, val normalizedName: String, val updatedAt: String)

const val SUGGESTION_LIMIT = 8

private val COMBINING_MARKS = Regex("""\p{M}""")

/**
 * A name as suggestions compare it: [normalizeItemName] with Polish letters as plain Latin (ą→a, ł→l, ó→o) and every
 * other combining accent dropped; spaces, punctuation and digits stay. Port of `foldForSuggestion` in
 * `src/lib/itemSpelling.ts`; ItemSpellingFixtureTest checks both fold alike.
 */
fun foldForSuggestion(name: String): String =
    Normalizer.normalize(normalizeItemName(name).replace('ł', 'l'), Normalizer.Form.NFD).replace(COMBINING_MARKS, "")

/**
 * Whether a suggestion fits what was typed: its folded name starts with the folded query ("mak", "mą" → "Mąka"), or
 * with the folded query in the spelling it would be saved in ("cukeir" → "Cukier"), so a typo the save corrects finds
 * the item it will become. Port of `suggestionMatches` in `src/lib/itemSpelling.ts`.
 */
fun suggestionMatches(query: String, name: String): Boolean {
    val folded = foldForSuggestion(name)
    return folded.startsWith(foldForSuggestion(query)) || folded.startsWith(foldForSuggestion(spellItemName(query)))
}

/**
 * The server's `getItemSuggestions` scoring, on the device: the dictionary (every name ever added, like
 * `user_item_history`) is a "user" candidate; a name on the current list is a "list" one, on another list a "user"
 * one; plus the fixed catalog. Each name keeps its best score. Empty query matches everything; otherwise a candidate
 * must start with the query, both folded by [foldForSuggestion].
 */
fun rankSuggestions(
    query: String,
    currentListId: String,
    rows: List<HistoryRow>,
    dictionary: List<DictionaryEntry>,
    exclude: Set<String> = emptySet(),
): List<Suggestion> {
    val normalizedQuery = normalizeItemName(query)
    val scored = HashMap<String, Pair<Suggestion, Double>>()

    fun add(suggestion: Suggestion, useCount: Int, lastUsedAt: String?) {
        if (!suggestionMatches(normalizedQuery, suggestion.normalizedName)) return
        val exactQuery = normalizedQuery.isNotEmpty() && suggestion.normalizedName == normalizedQuery
        val recency = lastUsedAt?.let { maxOf(0.0, parseIsoMillis(it) / 100_000_000_000.0) } ?: 0.0
        val score = suggestion.source.score + useCount * 8 + recency + 80 + (if (exactQuery) 500 else 0)
        val existing = scored[suggestion.normalizedName]
        if (existing == null || score > existing.second) scored[suggestion.normalizedName] = suggestion to score
    }

    rows.groupBy { it.normalizedName }.forEach { (normalizedName, group) ->
        val latest = group.maxBy { parseIsoMillis(it.updatedAt) }
        val source = if (group.any { it.listId == currentListId }) SuggestionSource.LIST else SuggestionSource.USER
        add(Suggestion(latest.name, normalizedName, source), group.size, latest.updatedAt)
    }
    for (entry in dictionary) {
        add(Suggestion(entry.name, entry.normalizedName, SuggestionSource.USER), entry.useCount, entry.lastUsedAt)
    }
    for (name in CATALOG_NAMES) add(Suggestion(name, normalizeItemName(name), SuggestionSource.CATALOG), 1, null)

    val collator = Collator.getInstance(Locale.ROOT)
    return scored.values
        .filter { it.first.normalizedName !in exclude }
        .sortedWith { a, b ->
            val byScore = b.second.compareTo(a.second)
            if (byScore != 0) byScore else collator.compare(a.first.name, b.first.name)
        }
        .take(SUGGESTION_LIMIT)
        .map { it.first }
}

/** `Date.parse` for the ISO strings this app writes; an unparsable time counts as no recency (JS would give NaN). */
private fun parseIsoMillis(iso: String): Long = runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
