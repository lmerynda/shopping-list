package com.lmerynda.shoppinglist.domain

import java.text.Normalizer

/**
 * Words a shopping list is made of, Polish and English, as a shopper writes them (singular and the usual plural).
 * Handwriting read on the phone is checked against these and the shopper's own past items; see [ScanVocabulary].
 */
val GROCERY_WORDS: List<String> = """
    jabłko jabłka gruszka gruszki banan banany pomarańcza pomarańcze mandarynki cytryna cytryny limonka limonki
    grejpfrut winogrona truskawki maliny borówki jagody wiśnie czereśnie śliwki brzoskwinie morele arbuz melon
    ananas kiwi awokado mango granat rodzynki daktyle figi orzechy migdały
    ziemniaki ziemniak marchew marchewka pietruszka seler por cebula cebule czosnek pomidor pomidory ogórek ogórki
    papryka sałata kapusta kalafior brokuł brokuły szpinak rzodkiewka rzodkiewki burak buraki dynia cukinia bakłażan
    fasola fasolka groszek kukurydza pieczarki grzyby koperek szczypiorek natka rukola kiełki
    mleko masło śmietana śmietanka jogurt jogurty kefir maślanka ser serek twaróg mozzarella parmezan feta jajka jajko
    chleb bułki bułka bagietka rogaliki tortilla drożdże
    mąka cukier sól pieprz olej oliwa ocet ryż makaron kasza płatki owsianka musli kakao kawa herbata miód dżem
    ketchup musztarda majonez sos przyprawy cynamon wanilia proszek soda żelatyna budyń kisiel czekolada ciastka
    herbatniki chipsy paluszki orzeszki
    mięso kurczak filet indyk wołowina wieprzowina schab boczek kiełbasa parówki szynka salami pasztet mielone
    ryba łosoś tuńczyk dorsz śledź krewetki
    woda sok soki napój piwo wino cola lemoniada
    lody mrożonki pizza pierogi
    papier ręczniki chusteczki mydło szampon pasta szczoteczka proszek płyn gąbki worki folia baterie
    apple apples banana bananas orange oranges lemon lemons lime grapes strawberries blueberries raspberries avocado
    avocados pear pears peach mango pineapple melon watermelon raisins nuts almonds
    potato potatoes carrot carrots onion onions garlic tomato tomatoes cucumber pepper peppers lettuce cabbage
    broccoli spinach mushrooms beans peas corn celery
    milk butter cream yogurt cheese eggs egg bread rolls bagels flour sugar salt oil rice pasta oats cereal coffee
    tea honey jam ketchup mustard mayonnaise chocolate cookies chips
    chicken beef pork ham bacon sausage sausages fish salmon tuna shrimp
    water juice beer wine soda
    soap shampoo toothpaste detergent tissues sponges batteries
""".trim().split(Regex("""\s+"""))

/** Line openings that name the list, not an item ("ZAKUPY", "Lista zakupów", "Shopping list"). */
private val HEADINGS = listOf("zakupy", "lista", "shopping", "groceries", "kupic")

/** Similarity at or above this snaps a read name to a known word; picked from the scan fixtures (ScanVocabularyTest). */
const val SNAP_SIMILARITY = 0.72

/**
 * Below [SNAP_SIMILARITY] a read name still snaps when it is at least this alike to a word and that word beats every
 * other known word by [SNAP_MARGIN] ("EDUA" is 0.58 cebula and 0.43 the next word: CEBULA). The vocabulary is closed,
 * so a reading far from everything but one word is that word. Picked from the scan fixtures and the shopper's phone
 * readings (ScanVocabularyTest): junk such as "XYZ" or "zz" sits at 0.5, every misreading meant at 0.58 or more.
 */
const val SNAP_FLOOR = 0.55

/** How far the best word must beat the runner-up below [SNAP_SIMILARITY]: "klej" (olej 0.63, kiwi 0.5) stays. */
const val SNAP_MARGIN = 0.14

/** The first line is a heading from this alike to a heading word ("ZAUY PL"); any other line only when nearly the word. */
private const val FIRST_LINE_HEADING_SIMILARITY = 0.6
private const val HEADING_SIMILARITY = 0.85

/**
 * Letter pairs handwriting recognition swaps (seen in ML Kit's readings of list photos: M read as W, I as L or T,
 * B as D, K as U in "CuulER", U as O in "COUER"): swapping them costs half an edit.
 */
private val LOOKALIKES = setOf("il", "it", "ij", "lt", "mw", "mn", "uv", "bd", "ao", "ce", "ku", "ou")

/** An I is a single stroke the reader loses or adds ("CUKIER" read as "COUER"): half an edit. */
private fun indel(c: Char): Double = if (c == 'i') 0.5 else 1.0

/** Lowercase, Polish letters as plain Latin (ą→a, ł→l, ż→z), letters and digits only: how two spellings compare. */
fun foldForMatch(text: String): String {
    val lower = text.lowercase().replace('ł', 'l')
    return Normalizer.normalize(lower, Normalizer.Form.NFD).filter { it.isLetterOrDigit() }
}

/** A swapped first letter costs more: it is the one a reader gets right most often ("klej" is not "olej"). */
private fun substitution(a: Char, b: Char, first: Boolean): Double = when {
    a == b -> 0.0
    "$a$b" in LOOKALIKES || "$b$a" in LOOKALIKES -> 0.5
    first -> 1.5
    else -> 1.0
}

/**
 * Damerau-Levenshtein distance (optimal string alignment) with half-cost [LOOKALIKES], a half-cost lost or added I
 * and a dearer first letter.
 */
fun scanDistance(a: String, b: String): Double {
    val d = Array(a.length + 1) { DoubleArray(b.length + 1) }
    for (i in 1..a.length) d[i][0] = d[i - 1][0] + indel(a[i - 1])
    for (j in 1..b.length) d[0][j] = d[0][j - 1] + indel(b[j - 1])
    for (i in 1..a.length) {
        for (j in 1..b.length) {
            var best = minOf(d[i - 1][j] + indel(a[i - 1]), d[i][j - 1] + indel(b[j - 1]), d[i - 1][j - 1] + substitution(a[i - 1], b[j - 1], i == 1 && j == 1))
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) best = minOf(best, d[i - 2][j - 2] + 1)
            d[i][j] = best
        }
    }
    return d[a.length][b.length]
}

/** 1 for the same word (ignoring case, Polish letters and spaces), down to 0: the distance over the longer word's length. */
fun scanSimilarity(read: String, known: String): Double {
    val a = foldForMatch(read)
    val b = foldForMatch(known)
    if (a.isEmpty() || b.isEmpty()) return 0.0
    return (1 - scanDistance(a, b) / maxOf(a.length, b.length)).coerceAtLeast(0.0)
}

/**
 * The known word closest to a read name, how alike they are, and how alike the next closest other word is
 * ([runnerUp], over every known word, also those too short to be taken; 0 when there is none).
 */
data class VocabularyMatch(val word: String, val similarity: Double, val ownItem: Boolean, val runnerUp: Double)

/**
 * The words a scan is checked against: the shopper's own item names first (their spelling wins), then [GROCERY_WORDS].
 */
class ScanVocabulary(ownItems: List<String>, words: List<String> = GROCERY_WORDS) {
    private val entries: List<Pair<String, Boolean>> = run {
        val seen = HashSet<String>()
        (ownItems.map { it.trim() to true } + words.map { it to false })
            .filter { (word, _) -> foldForMatch(word).isNotEmpty() && seen.add(foldForMatch(word)) }
    }

    /**
     * The closest known word when it is at least [SNAP_SIMILARITY] alike, or at least [SNAP_FLOOR] alike, ahead of
     * every other word by [SNAP_MARGIN] and no shorter than the reading ("notes" is not "nuts"); null otherwise.
     */
    fun match(read: String): VocabularyMatch? = closest(read)?.takeIf {
        it.similarity >= SNAP_SIMILARITY ||
            (it.similarity >= SNAP_FLOOR && it.similarity - it.runnerUp >= SNAP_MARGIN &&
                foldForMatch(it.word).length >= foldForMatch(read).length)
    }

    /**
     * The closest known word, however far, when no other word is as close. A word shorter than the reading by more
     * than a letter is never taken ("baterie AA" stays, not "baterie"), but it still counts as the runner-up.
     */
    fun closest(read: String): VocabularyMatch? {
        val folded = foldForMatch(read)
        if (folded.isEmpty()) return null
        val scored = entries.map { (word, own) -> Triple(word, own, scanSimilarity(read, word)) }
        val takeable = scored.filter { (word) -> folded.length - foldForMatch(word).length <= 1 }
        val best = takeable.maxByOrNull { it.third } ?: return null
        if (takeable.any { it !== best && it.third > best.third - 1e-9 }) return null
        val runnerUp = scored.filter { it !== best }.maxOfOrNull { it.third } ?: 0.0
        return VocabularyMatch(best.first, best.third, best.second, runnerUp)
    }
}

/**
 * True when [read] opens with a word naming the list ("ZAKUpy PL", "Lista"), and is no known item itself. The
 * [firstLine] of a list may be read loosely ("ZAUY PL"); elsewhere the word must be nearly exact.
 */
fun looksLikeHeading(read: String, vocabulary: ScanVocabulary, firstLine: Boolean): Boolean {
    val first = read.trim().split(Regex("""\s+""")).firstOrNull() ?: return false
    if (vocabulary.match(read) != null) return false
    val needed = if (firstLine) FIRST_LINE_HEADING_SIMILARITY else HEADING_SIMILARITY
    return HEADINGS.any { scanSimilarity(first, it) >= needed }
}

/** How the review screen shows a candidate. */
sealed interface ScanCheck {
    /** As read: a known word, or a reading the app trusts (better scan). */
    data object Known : ScanCheck

    /** Corrected to a known word; [read] is what the phone saw. */
    data class Snapped(val read: String) : ScanCheck

    /** No known word is close: kept as read, marked for the shopper to check. */
    data object Unsure : ScanCheck
}

data class ScanCandidate(val item: ScannedItem, val check: ScanCheck)

/**
 * Checks the phone's items against [vocabulary], top to bottom: a heading is dropped ([looksLikeHeading]), a name close to
 * a known word takes that word's spelling (the shopper's own items as they spelled them; built-in words in the case
 * the list was written in), anything else stays as read and is marked [ScanCheck.Unsure]. Names that end up the same
 * are kept once, with the larger quantity.
 */
fun checkScannedItems(items: List<ScannedItem>, vocabulary: ScanVocabulary): List<ScanCandidate> {
    val out = LinkedHashMap<String, ScanCandidate>()
    items.forEachIndexed { index, item ->
        if (looksLikeHeading(item.name, vocabulary, firstLine = index == 0)) return@forEachIndexed
        val match = vocabulary.match(item.name)
        val candidate = when {
            match == null -> ScanCandidate(item.copy(name = tidyCase(item.name)), ScanCheck.Unsure)
            else -> {
                val name = if (match.ownItem) match.word else inCaseOf(item.name, match.word)
                val same = name == item.name
                ScanCandidate(item.copy(name = name), if (same) ScanCheck.Known else ScanCheck.Snapped(item.name))
            }
        }
        val key = normalizeItemName(candidate.item.name)
        val earlier = out[key]
        out[key] = if (earlier == null) {
            candidate
        } else {
            earlier.copy(item = earlier.item.copy(quantity = maxOf(earlier.item.quantity, candidate.item.quantity)))
        }
    }
    return out.values.toList()
}

private fun upperShare(text: String): Double {
    val letters = text.filter { it.isLetter() }
    return if (letters.isEmpty()) 0.0 else letters.count { it.isUpperCase() }.toDouble() / letters.length
}

/** [word] in the case [read] was written in: capitals ("CUKIER"), a capital first ("Cukier"), or lowercase. */
fun inCaseOf(read: String, word: String): String = when {
    upperShare(read) >= 0.5 -> word.uppercase()
    read.trim().firstOrNull()?.isUpperCase() == true -> word.lowercase().replaceFirstChar { it.uppercase() }
    else -> word.lowercase()
}

/** A name whose case is mixed letter by letter ("CyTRYNY", "ZAKUpy") written in its mostly-used case; others as they are. */
fun tidyCase(read: String): String {
    val share = upperShare(read)
    return when {
        share >= 0.5 && share < 1.0 -> read.uppercase()
        else -> read
    }
}
