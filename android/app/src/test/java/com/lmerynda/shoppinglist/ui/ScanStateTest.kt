package com.lmerynda.shoppinglist.ui

import com.lmerynda.shoppinglist.BuildConfig
import org.junit.Assert.assertFalse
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
}
