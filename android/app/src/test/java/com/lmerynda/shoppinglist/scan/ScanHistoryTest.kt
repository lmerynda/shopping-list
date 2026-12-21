package com.lmerynda.shoppinglist.scan

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScanHistoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun names(dir: File) = dir.list()!!.sorted()

    @Test
    fun aScanIsKeptAsPhotoAndReadingBesideTheEarlierOnes() {
        val dir = File(tmp.root, "absent/scan-history")
        saveScanHistory(dir, byteArrayOf(1, 2), """{"review":[{"name":"Mąka"}]}""", now = 10)
        saveScanHistory(dir, byteArrayOf(3), "{}", now = 20)
        assertEquals(listOf("scan-10.jpg", "scan-10.json", "scan-20.jpg", "scan-20.json"), names(dir))
        assertArrayEquals(byteArrayOf(1, 2), File(dir, "scan-10.jpg").readBytes())
        assertEquals("""{"review":[{"name":"Mąka"}]}""", File(dir, "scan-10.json").readText())
    }

    @Test
    fun onlyTheNewestStayCountedByTimeNotByName() {
        val dir = tmp.newFolder("scan-history")
        // As names, "scan-9" sorts after "scan-10".
        for (now in 8L..11L) saveScanHistory(dir, byteArrayOf(0), "{}", now, max = 2)
        assertEquals(listOf("scan-10.jpg", "scan-10.json", "scan-11.jpg", "scan-11.json"), names(dir))
    }

    @Test
    fun aPhotoWhoseReadingWasNeverWrittenGoesInItsTurn() {
        val dir = tmp.newFolder("scan-history")
        File(dir, "scan-1.jpg").writeBytes(byteArrayOf(0))
        for (now in 2L..3L) saveScanHistory(dir, byteArrayOf(0), "{}", now, max = 2)
        assertEquals(listOf("scan-2.jpg", "scan-2.json", "scan-3.jpg", "scan-3.json"), names(dir))
    }
}
