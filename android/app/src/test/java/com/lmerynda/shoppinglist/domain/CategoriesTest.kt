package com.lmerynda.shoppinglist.domain

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoriesTest {
    private val fixture: JSONArray =
        JSONArray(checkNotNull(javaClass.classLoader!!.getResource("name-fixture.json")).readText(Charsets.UTF_8))

    @Test
    fun fixtureIsTheGeneratedOne() {
        assertEquals(70, fixture.length())
    }

    @Test
    fun normalizeMatchesTheTypeScript() {
        for (i in 0 until fixture.length()) {
            val case = fixture.getJSONObject(i)
            assertEquals("normalize(${case.getString("name")})", case.getString("normalized"), normalizeItemName(case.getString("name")))
        }
    }

    @Test
    fun categoryMatchesTheTypeScript() {
        for (i in 0 until fixture.length()) {
            val case = fixture.getJSONObject(i)
            assertEquals("category(${case.getString("name")})", case.getString("category"), inferDefaultCategory(case.getString("name")))
        }
    }

    @Test
    fun normalizeEdgeCases() {
        assertEquals("", normalizeItemName(""))
        assertEquals("", normalizeItemName("   "))
        assertEquals("milk", normalizeItemName("  MILK  "))
        assertEquals("whole milk", normalizeItemName("Whole   milk"))
        assertEquals("jabłka", normalizeItemName("Jabłka"))
        assertEquals("milk", normalizeItemName(" Milk "))
    }

    @Test
    fun keywordOrderDecidesOverlaps() {
        // "bread crumbs" is pantry (checked before bakery), "ice cream" is dairy (cream is checked before frozen).
        assertEquals("pantry", inferDefaultCategory("Bread crumbs"))
        assertEquals("dairy", inferDefaultCategory("Ice cream"))
        assertEquals("bakery", inferDefaultCategory("bread"))
        assertEquals("other", inferDefaultCategory(""))
        assertEquals("other", inferDefaultCategory("Jabłka"))
    }

    @Test
    fun defaultCategoriesAreThePwaOnes() {
        assertEquals(
            listOf("produce", "dairy", "meat", "pantry", "frozen", "bakery", "household", "pharmacy", "other"),
            DEFAULT_CATEGORIES.map { it.key },
        )
        assertEquals(listOf(10, 20, 30, 40, 50, 60, 70, 80, 90), DEFAULT_CATEGORIES.map { it.sortOrder })
        assertEquals("Dairy", categoryLabel("dairy"))
        assertEquals("Other", categoryLabel("unknown"))
    }

    private data class Row(
        val id: String,
        override val categoryKey: String,
        override val createdAt: String,
        override val completedAt: String? = null,
    ) : CategorizedItem

    @Test
    fun sortsByCategoryOrderThenCreatedAt() {
        val items = listOf(
            Row("other", "other", "2026-01-01T00:00:00.000Z"),
            Row("milk2", "dairy", "2026-01-02T00:00:00.000Z"),
            Row("apple", "produce", "2026-01-03T00:00:00.000Z"),
            Row("milk1", "dairy", "2026-01-01T00:00:00.000Z"),
        )
        assertEquals(listOf("apple", "milk1", "milk2", "other"), sortCategories(items).map { it.id })
    }

    @Test
    fun multiDigitSortOrdersCompareNumerically() {
        val order = mapOf("a" to 9, "b" to 10, "c" to 100)
        val items = listOf(Row("c", "c", "t"), Row("b", "b", "t"), Row("a", "a", "t"))
        assertEquals(listOf("a", "b", "c"), sortCategories(items, order).map { it.id })
    }

    @Test
    fun unknownCategoriesGoLastAndNegativeOrdersFirst() {
        val order = mapOf("neg" to -5, "zero" to 0)
        val items = listOf(Row("x", "mystery", "1"), Row("z", "zero", "1"), Row("n", "neg", "1"))
        assertEquals(listOf("n", "z", "x"), sortCategories(items, order).map { it.id })
    }

    @Test
    fun completedSortByCompletedAtDescending() {
        val items = listOf(
            Row("old", "dairy", "2026-01-01T00:00:00.000Z", "2026-01-05T00:00:00.000Z"),
            Row("new", "dairy", "2026-01-02T00:00:00.000Z", "2026-01-09T00:00:00.000Z"),
            Row("veg", "produce", "2026-01-03T00:00:00.000Z", "2026-01-01T00:00:00.000Z"),
        )
        assertEquals(listOf("veg", "new", "old"), sortCategories(items).map { it.id })
    }

    @Test
    fun equalTimestampsKeepInputOrder() {
        val t = "2026-01-01T00:00:00.000Z"
        val active = listOf(Row("first", "dairy", t), Row("second", "dairy", t), Row("third", "dairy", t))
        assertEquals(listOf("first", "second", "third"), sortCategories(active).map { it.id })
        val done = listOf(Row("first", "dairy", t, t), Row("second", "dairy", t, t))
        assertEquals(listOf("first", "second"), sortCategories(done).map { it.id })
    }

    @Test
    fun emptyListSortsToEmpty() {
        assertTrue(sortCategories(emptyList<Row>()).isEmpty())
    }
}
