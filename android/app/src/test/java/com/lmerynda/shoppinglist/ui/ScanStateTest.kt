package com.lmerynda.shoppinglist.ui

import com.lmerynda.shoppinglist.BuildConfig
import com.lmerynda.shoppinglist.domain.ScanCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanStateTest {
    private val everyState = listOf(
        BetterScan.SignedOut, BetterScan.Offered, BetterScan.Running, BetterScan.Failed("Better scan failed. Try again."), BetterScan.Done,
    )

    @Test
    fun betterScanIsOffInTheBuild() {
        // Off in both variants until the server has a Claude key; defaultConfig sets it once for dev and official.
        assertFalse(BuildConfig.BETTER_SCAN)
    }

    @Test
    fun theReviewScreenOffersNoBetterScanInAnyStateOfThisBuild() {
        for (better in everyState) assertFalse("$better", ScanState(phase = ScanPhase.Ready, better = better).offersBetterScan)
    }

    @Test
    fun turnedOnItIsOfferedUntilClaudesItemsAreShown() {
        for (better in everyState - BetterScan.Done) assertTrue("$better", ScanState(better = better, betterScanEnabled = true).offersBetterScan)
        assertFalse(ScanState(better = BetterScan.Done, betterScanEnabled = true).offersBetterScan)
    }

    private fun state(items: Int, spots: Int) = ScanState(
        phase = ScanPhase.Ready,
        items = List(items) { ReviewItem(it.toLong(), "łosoś $it", 1, ScanCheck.Known) } +
            List(spots) { ReviewItem(100L + it, "", 1, ScanCheck.Known, unread = true) },
    )

    @Test
    fun theReviewAsksIfThatIsAllAndCountsTheUnreadSpots() {
        assertEquals("7 items, 2 spots not read. Is that all?", state(7, 2).question)
        assertEquals("9 items. Is that all?", state(9, 0).question)
        assertEquals("1 item, 1 spot not read. Is that all?", state(1, 1).question)
        assertEquals("0 items, 12 spots not read. Is that all?", state(0, 12).question)
        assertNull(state(0, 0).question)
    }

    @Test
    fun aSpotCountsAsAnItemOnceTypedIntoAndIsNeverAddedEmpty() {
        val before = state(7, 2)
        assertEquals(7, before.addable)
        val typed = before.copy(items = before.items.map { if (it.key == 100L) it.copy(name = "masło") else it })
        assertEquals(8, typed.addable)
        assertEquals("8 items, 1 spot not read. Is that all?", typed.question)
        // Only spaces is still an open spot; a row of the shopper's own left empty is not a spot.
        assertEquals(2, before.copy(items = before.items.map { if (it.key == 100L) it.copy(name = "  ") else it }).openSpots)
        assertEquals(0, ScanState(items = listOf(ReviewItem(1, "", 1, ScanCheck.Known))).openSpots)
    }

    @Test
    fun theReviewIsKeptWithTheRowEachItemCameFrom() {
        // Read: ser, mleko (removed), a spot filled, a spot left, a name emptied; then a line the shopper added.
        val state = ScanState(
            items = listOf(
                ReviewItem(0, " Ser żółty ", 12, ScanCheck.Known, row = 0),
                ReviewItem(2, "Masło", 1, ScanCheck.Known, unread = true, row = 2),
                ReviewItem(3, " ", 1, ScanCheck.Known, unread = true, row = 3),
                ReviewItem(4, "", 1, ScanCheck.Known, row = 4),
                ReviewItem(5, "Ryż", 1, ScanCheck.Known),
            ),
        )
        val review = state.reviewJson()
        assertEquals(4, review.length())
        assertEquals("Ser żółty", review.getJSONObject(0).getString("name"))
        assertEquals(12, review.getJSONObject(0).getInt("quantity"))
        assertEquals(listOf(0, 2, 3), (0..2).map { review.getJSONObject(it).getInt("row") })
        assertTrue(review.getJSONObject(2).getBoolean("unfilled"))
        assertFalse(review.getJSONObject(3).has("row"))
        assertEquals(0, ScanState().reviewJson().length())
    }
}
