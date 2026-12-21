package com.lmerynda.shoppinglist.scan

import com.lmerynda.shoppinglist.domain.ScanCheck
import com.lmerynda.shoppinglist.domain.ScanRow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The rows a review opened with, as recorded beside the raw reading: an item as its name and quantity, an unread spot
 * as {"unread": true}. "read" is what the phone saw, when the item was corrected to a known word.
 */
fun rowsJson(rows: List<ScanRow>): JSONArray = JSONArray(
    rows.map { row ->
        when (row) {
            is ScanRow.Read -> JSONObject().put("name", row.candidate.item.name).put("quantity", row.candidate.item.quantity)
                .apply { (row.candidate.check as? ScanCheck.Snapped)?.let { put("read", it.read) } }
            is ScanRow.Unread -> JSONObject().put("unread", true)
        }
    },
)

/**
 * Keeps the raw reading of the last scan in [dir] (the app's `scans/` folder, see [scanPhotoDir]) so
 * `adb pull /sdcard/Android/data/<applicationId>/files/scans/` always gets photo and reading together, long after the
 * ScanReading logcat line has rolled out of the phone's log buffer. A camera photo lives in [dir] already: its reading
 * takes the photo's name with `.json` ([photoName], "scan-1797192208576.jpg" → "scan-1797192208576.json"). A photo
 * picked from the gallery stays where it is ([photoName] null) and its reading is `scan-<[now]>.json`. Only the last
 * scan is kept: every other file in [dir] goes, the photo being read excepted. Returns the file written.
 */
fun saveScanReading(dir: File, photoName: String?, json: String, now: Long): File {
    dir.mkdirs()
    val base = photoName?.substringBeforeLast('.') ?: "scan-$now"
    val reading = File(dir, "$base.json")
    dir.listFiles()?.filter { it.isFile && it.name != photoName && it.name != reading.name }?.forEach { it.delete() }
    reading.writeText(json)
    return reading
}
