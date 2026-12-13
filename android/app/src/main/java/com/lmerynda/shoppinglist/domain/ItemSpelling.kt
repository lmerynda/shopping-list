package com.lmerynda.shoppinglist.domain

/**
 * The spelling an item name is kept in: each word that is a [GROCERY_WORDS] word written without its Polish letters
 * ("Maka" → "Mąka", "MASLO" → "MASŁO", "maslanka" → "maślanka") or with two neighbouring letters swapped ("Cukeir" →
 * "Cukier") takes the dictionary word's spelling, in the case it was written in ([inCaseOf]). Everything else stays as
 * written.
 *
 * The bar for a typo is one swap of neighbouring letters in a word of four letters or more, and nothing looser. A
 * swap rarely makes another real word, while one changed, lost or added letter is how Polish inflects: "kasze",
 * "ryby", "serki", "Seler" are each one or two such edits from a dictionary word ("kasza", "ryba", "serek", "ser") and
 * are words of their own. A word that is itself in the dictionary is never changed, so two distinct dictionary words
 * never merge ("kasza" and "kawa", "Ser" and "Seler"); a name near no dictionary word ("Mleczko", "Kawior",
 * "BATERIE AA") is kept as written; and when a swap fits two dictionary words neither is taken.
 *
 * Used by the scan, after a reading is settled, and by [com.lmerynda.shoppinglist.db.Repository] for every name it
 * stores, so the device's item dictionary keeps one spelling per item. Port of `src/lib/itemSpelling.ts`, which the
 * server applies to every name it stores; ItemSpellingFixtureTest checks both give the same spelling.
 */
class ItemSpelling(words: List<String> = GROCERY_WORDS) {
    /** Folded word → its spelling, or null when two dictionary words fold alike with different letters. */
    private val byFold: Map<String, String?> = words.groupBy { foldForMatch(it) }
        .mapValues { (_, spellings) -> spellings.map { it.lowercase() }.distinct().singleOrNull() }

    fun spell(name: String): String = WORD.replace(name) { spellWord(it.value) }

    private fun spellWord(word: String): String {
        val folded = foldForMatch(word)
        if (folded.length != word.length) return word // digits, hyphens or apostrophes: not a plain word
        if (byFold.containsKey(folded)) {
            val known = byFold[folded] ?: return word
            return if (known == word.lowercase()) word else inCaseOf(word, known)
        }
        if (folded.length < TYPO_MIN_LENGTH) return word
        val fixes = folded.indices.drop(1)
            .filter { folded[it] != folded[it - 1] }
            .mapNotNull { byFold[swap(folded, it)] }
            .distinct()
        return fixes.singleOrNull()?.let { inCaseOf(word, it) } ?: word
    }

    private fun swap(text: String, at: Int): String =
        text.substring(0, at - 1) + text[at] + text[at - 1] + text.substring(at + 1)

    private companion object {
        val WORD = Regex("""\S+""")

        /** A swap in a three-letter word changes two of its three letters: too much to call a typo. */
        const val TYPO_MIN_LENGTH = 4
    }
}

private val DEFAULT_SPELLING = ItemSpelling()

/** [name] in the dictionary's spelling where it is plainly a dictionary word mistyped; see [ItemSpelling]. */
fun spellItemName(name: String): String = DEFAULT_SPELLING.spell(name)

/**
 * The item dictionary with every name in its [spellItemName] spelling, one entry per normalized name: entries that
 * now share a name merge, keeping the higher use count and the latest use, under the spelling of an entry already
 * spelled so, or else of the most recently used one. Entries already spelled so come back unchanged, so running it
 * again changes nothing.
 */
fun respellDictionary(entries: List<DictionaryEntry>): List<DictionaryEntry> =
    entries.groupBy { normalizeItemName(spellItemName(it.name)) }.map { (key, group) ->
        val name = group.firstOrNull { it.normalizedName == key && spellItemName(it.name) == it.name }?.name
            ?: spellItemName(group.maxBy { it.lastUsedAt }.name)
        DictionaryEntry(name, key, group.maxOf { it.useCount }, group.maxOf { it.lastUsedAt })
    }
