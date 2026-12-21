package com.lmerynda.shoppinglist.scan

import java.io.File

/** How many scans are kept: at 0.2 to 0.5 MB each, 50 MB at most. */
const val SCAN_HISTORY_MAX = 100

/**
 * Keeps a scan whose items were added in [dir] ([scanHistoryDir]) as `scan-<[now]>.jpg` and `.json`: the photo, what
 * the phone read, and the review as the shopper left it. Together they say what was misread, missed or taken for a
 * line, so the reading can be improved later (scripts/scan-trial.ts). Only the newest [max] scans stay.
 */
fun saveScanHistory(dir: File, photo: ByteArray, json: String, now: Long, max: Int = SCAN_HISTORY_MAX) {
    dir.mkdirs()
    // The reading last: a scan with one is complete.
    File(dir, "scan-$now.jpg").writeBytes(photo)
    File(dir, "scan-$now.json").writeText(json)
    val scans = dir.listFiles()!!.groupBy { it.name.removePrefix("scan-").substringBefore('.').toLongOrNull() ?: 0 }
    for (time in scans.keys.sortedDescending().drop(max)) scans.getValue(time).forEach { it.delete() }
}
