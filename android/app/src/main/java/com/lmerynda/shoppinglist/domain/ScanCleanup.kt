package com.lmerynda.shoppinglist.domain

/** One line of text read from a photo. [cutOff]: it touches the photo's edge, so it is probably only part of a line. */
data class ScanLine(val text: String, val cutOff: Boolean = false)

/** A candidate item from a photo, before the shopper reviews it. */
data class ScannedItem(val name: String, val quantity: Int)

const val SCAN_QUANTITY_MAX = 99

// "(!)", "(pilne)": notes in brackets. A bracket left open by the end of the line goes too.
private val NOTE = Regex("""\([^)]*\)?|\[[^]]*]?""")
// What is left of a "(!)" whose "(" was not read: "OLEJ )", "OLEJ !)", and "!" misread as l, I or |.
private val NOTE_TAIL = Regex("""\s[!lI|]?[)\]]$""")
// Bullets, dashes and checkboxes in front of the name, and list numbers such as "1." or "2)".
private val LEADING_MARK = Regex("""^(?:[-–—•*·>□☐✓✔]+|\d{1,2}[.)])\s*""")
// "2x", "2 x", "x2", "×2", "2 szt", "2szt." at the start or end, as a separate word: "12x" is 12, never 2.
private val QUANTITY_END = Regex("""(?:^|\s)(?:(\d{1,3})\s*[xX×]|[xX×]\s*(\d{1,3})|(\d{1,3})\s*szt\.?)$""")
private val QUANTITY_START = Regex("""^(?:(\d{1,3})\s*[xX×]|[xX×]\s*(\d{1,3}))\s+""")
// Marks left around a name once notes are gone: "OLEJ !", "MASŁO -", "rodzynki,".
private val STRAY_EDGES = Regex("""^[\s!?.,;:*\-–—]+|[\s!?.,;:*\-–—]+$""")

/**
 * Turns the lines read from a photo of a shopping list into candidate items: notes such as "(!)" are dropped, "2x" /
 * "x2" become the quantity, and lines with no name left (empty, a note on its own, a fragment cut off at the photo's
 * edge, or a word broken off with a hyphen) are left out. Names keep the list's own spelling, case and language.
 * A name that comes twice is kept once, with the larger quantity.
 */
fun cleanScannedLines(lines: List<ScanLine>): List<ScannedItem> {
    val items = LinkedHashMap<String, ScannedItem>()
    for (line in lines) {
        if (line.cutOff) continue
        val item = cleanScannedLine(line.text) ?: continue
        val key = normalizeItemName(item.name)
        val earlier = items[key]
        items[key] = if (earlier == null) item else earlier.copy(quantity = maxOf(earlier.quantity, item.quantity))
    }
    return items.values.toList()
}

/** One line as an item, or null when nothing that reads as a name is left. */
fun cleanScannedLine(raw: String): ScannedItem? {
    var text = raw.replace(NOTE, " ").replace(Regex("""\s+"""), " ").trim().replace(NOTE_TAIL, "")
    text = text.replace(LEADING_MARK, "")
    // A hyphen at the end means the word goes on in a line the photo didn't catch.
    if (Regex("""\p{L}-$""").containsMatchIn(text)) return null
    var quantity = 1
    QUANTITY_END.find(text)?.let { match ->
        quantity = match.groupValues.drop(1).first { it.isNotEmpty() }.toInt()
        text = text.substring(0, match.range.first)
    } ?: QUANTITY_START.find(text)?.let { match ->
        quantity = match.groupValues.drop(1).first { it.isNotEmpty() }.toInt()
        text = text.substring(match.range.last + 1)
    }
    text = text.replace(STRAY_EDGES, "")
    // Under two letters is a stray mark or a fragment, not a product.
    if (text.count { it.isLetter() } < 2) return null
    val name = validItemName(text) ?: return null
    return ScannedItem(name, quantity.coerceIn(1, SCAN_QUANTITY_MAX))
}

/** What goes on the list: the name, with "x2" after it when more than one is needed (the item has no quantity of its own). */
fun ScannedItem.listName(): String = if (quantity > 1) "$name x$quantity" else name
