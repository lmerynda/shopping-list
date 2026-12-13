package com.lmerynda.shoppinglist.scan

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ScanReadingFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun names(dir: File) = dir.list()!!.sorted()

    @Test
    fun aCameraPhotosReadingSitsBesideItUnderTheSameName() {
        val dir = tmp.newFolder("scans")
        File(dir, "scan-1797192208576.jpg").writeText("photo")
        val file = saveScanReading(dir, "scan-1797192208576.jpg", """{"lines":[]}""", now = 5)
        assertEquals(listOf("scan-1797192208576.jpg", "scan-1797192208576.json"), names(dir))
        assertEquals("""{"lines":[]}""", file.readText())
    }

    @Test
    fun aPickedPhotosReadingIsNamedByTimeAndReplacesTheLastScan() {
        val dir = tmp.newFolder("scans")
        File(dir, "scan-1.jpg").writeText("old photo")
        File(dir, "scan-1.json").writeText("old reading")
        saveScanReading(dir, null, "new", now = 1797192300000)
        assertEquals(listOf("scan-1797192300000.json"), names(dir))
    }

    @Test
    fun theNextShotReplacesTheReadingAndKeepsOnlyItsOwnPhoto() {
        val dir = tmp.newFolder("scans")
        saveScanReading(dir, null, "picked", now = 10)
        File(dir, "scan-20.jpg").writeText("photo")
        saveScanReading(dir, "scan-20.jpg", "camera ąę", now = 30)
        assertEquals(listOf("scan-20.jpg", "scan-20.json"), names(dir))
        assertEquals("camera ąę", File(dir, "scan-20.json").readText())
        // The same photo read again overwrites its reading.
        saveScanReading(dir, "scan-20.jpg", "again", now = 40)
        assertEquals("again", File(dir, "scan-20.json").readText())
    }

    @Test
    fun aMissingFolderIsMade() {
        val dir = File(tmp.root, "absent/scans")
        saveScanReading(dir, null, "{}", now = 0)
        assertEquals(listOf("scan-0.json"), names(dir))
    }
}
