package com.lmerynda.shoppinglist.domain

/**
 * Port of `src/lib/categories.ts`. Behaviour must match the TypeScript byte for byte: the fixture in
 * `app/src/test/resources/name-fixture.json` is generated from the TypeScript (`node android/tools/gen-name-fixture.mjs`).
 */
data class CategoryDefinition(val key: String, val label: String, val sortOrder: Int)

val DEFAULT_CATEGORIES: List<CategoryDefinition> = listOf(
    CategoryDefinition("produce", "Produce", 10),
    CategoryDefinition("dairy", "Dairy", 20),
    CategoryDefinition("meat", "Meat", 30),
    CategoryDefinition("pantry", "Pantry", 40),
    CategoryDefinition("frozen", "Frozen", 50),
    CategoryDefinition("bakery", "Bakery", 60),
    CategoryDefinition("household", "Household", 70),
    CategoryDefinition("pharmacy", "Pharmacy", 80),
    CategoryDefinition("other", "Other", 90),
)

val DEFAULT_CATEGORY_ORDER: Map<String, Int> = DEFAULT_CATEGORIES.associate { it.key to it.sortOrder }

// JavaScript's `\b` is ASCII-only, while Android's ICU regex treats letters such as "ą" as word characters.
// Explicit ASCII lookarounds keep "ąmilk" behaving like the TypeScript.
private fun words(alternatives: String) = Regex("(?<![A-Za-z0-9_])($alternatives)(?:e?s)?(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

private val KEYWORD_MAP: List<Pair<Regex, String>> = listOf(
    words("apple|banana|bananas|blueberry|blueberries|lettuce|onion|tomato|avocado|pepper|potato|orange|grape") to "produce",
    words("milk|cheese|yogurt|butter|cream|egg") to "dairy",
    words("chicken|beef|pork|fish|salmon|turkey|sausage") to "meat",
    words("rice|pasta|flour|sugar|oil|coffee|tea|cereal|bread crumbs") to "pantry",
    words("ice cream|frozen|pizza") to "frozen",
    words("bread|bagel|bun|croissant|muffin") to "bakery",
    words("soap|shampoo|detergent|refill|trash bag|paper towel|toilet paper") to "household",
    words("toothpaste|vitamin|painkiller|bandage|medicine") to "pharmacy",
)

/** JavaScript's whitespace set (what `String.prototype.trim` and `\s` use). Kotlin's differs at the edges. */
private const val JS_WHITESPACE = "\t\n\u000B\u000C\r                  　﻿"
private val JS_WHITESPACE_RUN = Regex(JS_WHITESPACE.toList().joinToString("", "[", "]+") { "\\u%04X".format(it.code) })

fun isJsWhitespace(c: Char): Boolean = JS_WHITESPACE.indexOf(c) >= 0

/** `String.prototype.trim()`. */
fun jsTrim(value: String): String = value.trim(::isJsWhitespace)

/** `name.trim().toLowerCase().replace(/\s+/g, " ")`. */
fun normalizeItemName(name: String): String = jsTrim(name).lowercase().replace(JS_WHITESPACE_RUN, " ")

fun inferDefaultCategory(name: String): String {
    val normalized = normalizeItemName(name)
    for ((match, category) in KEYWORD_MAP) {
        if (match.containsMatchIn(normalized)) return category
    }
    return "other"
}

interface CategorizedItem {
    val categoryKey: String
    val completedAt: String?
    val createdAt: String
}

/** Category order, then completedAt descending when both are completed, else createdAt ascending. Stable, like JS sort. */
fun <T : CategorizedItem> sortCategories(items: List<T>, categoryOrder: Map<String, Int> = DEFAULT_CATEGORY_ORDER): List<T> =
    items.sortedWith { left, right ->
        val leftOrder = categoryOrder[left.categoryKey]?.toLong() ?: MAX_SAFE_INTEGER
        val rightOrder = categoryOrder[right.categoryKey]?.toLong() ?: MAX_SAFE_INTEGER
        val leftCompleted = left.completedAt
        val rightCompleted = right.completedAt
        when {
            leftOrder != rightOrder -> leftOrder.compareTo(rightOrder)
            // JS treats "" as falsy, so an empty completedAt falls through to createdAt.
            !leftCompleted.isNullOrEmpty() && !rightCompleted.isNullOrEmpty() -> rightCompleted.compareTo(leftCompleted)
            else -> left.createdAt.compareTo(right.createdAt)
        }
    }

private const val MAX_SAFE_INTEGER = 9007199254740991L

fun categoryLabel(key: String): String = DEFAULT_CATEGORIES.firstOrNull { it.key == key }?.label ?: "Other"
