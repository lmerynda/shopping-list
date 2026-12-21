package com.lmerynda.shoppinglist.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.lmerynda.shoppinglist.BuildConfig
import com.lmerynda.shoppinglist.domain.LineBox
import com.lmerynda.shoppinglist.domain.ScanLine
import com.lmerynda.shoppinglist.domain.ScanRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

/** Longest side of the photo kept in memory: enough for handwriting, small enough for any phone. */
private const val WORKING_SIDE = 2048

/** Longest side sent for a better scan: the most a Claude vision model uses before it scales down itself. */
private const val UPLOAD_SIDE = 1568

/**
 * Where the camera writes a scan photo and every scan's raw reading goes ([saveScanReading]): the app's own external
 * files (no storage permission), so the last photo of a field scan and what ML Kit read from it can be pulled from any
 * build, the official release app included, with `adb pull /sdcard/Android/data/<applicationId>/files/scans/`. Shared
 * through the FileProvider in res/xml/scan_paths.xml, whose authority is `<applicationId>.scans`.
 */
fun scanPhotoDir(context: Context): File = checkNotNull(context.getExternalFilesDir("scans")) { "shared storage is not mounted" }

/**
 * Where the scans whose items were added are kept with their corrections ([saveScanHistory]). They stay on the phone,
 * get pulled over adb like [scanPhotoDir], and go when the shopper signs out.
 */
fun scanHistoryDir(context: Context): File = checkNotNull(context.getExternalFilesDir("scan-history")) { "shared storage is not mounted" }

/**
 * Loads the photo at [uri] upright (ImageDecoder applies the EXIF rotation), scaled down to [WORKING_SIDE] at most.
 * Throws IOException when it can't be read.
 */
suspend fun loadPhoto(context: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    val photo = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        // Software pixels: ML Kit and JPEG encoding both read them.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = max(info.size.width, info.size.height)
        if (longest > WORKING_SIDE) {
            val scale = WORKING_SIDE.toFloat() / longest
            decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
        }
    }
    // The review draws strips of it at about a third of their size: without smaller copies thin strokes break up.
    photo.setHasMipMap(true)
    photo
}

/** The text reader isn't on the phone and couldn't be fetched (no connection, or Play services refused). */
class TextReaderUnavailable : IOException("The text reader isn't on this phone yet")

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
}

/**
 * Play services fetches the recognition model on first use, not with the app (the manifest asks for it at install,
 * which Play honours only for Play installs). Waits for it, up to [limitMillis]; throws [TextReaderUnavailable].
 */
private suspend fun ensureTextReader(context: Context, recognizer: com.google.mlkit.vision.text.TextRecognizer, limitMillis: Long) {
    val modules = ModuleInstall.getClient(context)
    if (modules.areModulesAvailable(recognizer).await().areModulesAvailable()) return
    val installed = withTimeoutOrNull(limitMillis) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : InstallStatusListener {
                override fun onInstallStatusUpdated(update: ModuleInstallStatusUpdate) {
                    val done = when (update.installState) {
                        InstallState.STATE_COMPLETED -> true
                        InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> false
                        else -> return
                    }
                    modules.unregisterListener(this)
                    if (continuation.isActive) continuation.resume(done)
                }
            }
            continuation.invokeOnCancellation { modules.unregisterListener(listener) }
            modules.installModules(ModuleInstallRequest.newBuilder().addApi(recognizer).setListener(listener).build())
                .addOnSuccessListener { response ->
                    if (response.areModulesAlreadyInstalled() && continuation.isActive) {
                        modules.unregisterListener(listener)
                        continuation.resume(true)
                    }
                }
                .addOnFailureListener { if (continuation.isActive) continuation.resume(false) }
        }
    }
    if (installed != true) throw TextReaderUnavailable()
}

/** What ML Kit read from a photo: its lines, top to bottom, and [json], the same as recorded for debugging. */
class PhotoReading(val lines: List<ScanLine>, val json: JSONObject)

/**
 * Reads the photo's text on the phone with ML Kit (Play services' Latin model, which covers Polish letters): every
 * line, top to bottom, marked [ScanLine.cutOff] when it touches the photo's edge. In the official app the first scan
 * may wait for Play services to fetch the model; the dev app has it bundled.
 */
suspend fun readPhoto(context: Context, photo: Bitmap): PhotoReading {
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        if (!BuildConfig.TEXT_MODEL_BUNDLED) ensureTextReader(context, recognizer, limitMillis = 90_000)
        val text: Text = recognizer.process(InputImage.fromBitmap(photo, 0)).await()
        val lines = text.textBlocks.flatMap { it.lines }
            .sortedBy { it.boundingBox?.centerY() ?: 0 }
            .map { line ->
                val box = line.boundingBox?.let { LineBox(it.left, it.top, it.right, it.bottom) }
                ScanLine(line.text, box?.touchesEdge(photo.width, photo.height) == true, box)
            }
        return PhotoReading(lines, readingJson(photo, text))
    } finally {
        recognizer.close()
    }
}

/** Every line ML Kit read, with its text, box and confidence. */
private fun readingJson(photo: Bitmap, text: Text): JSONObject {
    val lines = JSONArray()
    for (line in text.textBlocks.flatMap { it.lines }) {
        val box = line.boundingBox
        lines.put(
            JSONObject()
                .put("text", line.text)
                .put("box", JSONArray(listOf(box?.left, box?.top, box?.right, box?.bottom)))
                .put("confidence", line.confidence.toDouble()),
        )
    }
    return JSONObject().put("width", photo.width).put("height", photo.height).put("lines", lines)
}

/**
 * Logs a reading, one JSON line per photo (tag ScanReading), in every build, and saves the same JSON in
 * [scanPhotoDir] ([saveScanReading]), beside the camera photo when [photoUri] is one: what ML Kit read and the [rows]
 * the review opened with. A list misread in the field, even by the official release app, becomes a test fixture from
 * one `adb pull` of that folder; the log line alone rolls out of a phone's log buffer within minutes.
 */
suspend fun recordReading(context: Context, photoUri: Uri, reading: PhotoReading, rows: List<ScanRow>) {
    val json = reading.json.put("rows", rowsJson(rows)).toString()
    Log.i("ScanReading", json)
    val cameraPhoto = photoUri.authority == context.packageName + ".scans"
    withContext(Dispatchers.IO) {
        try {
            saveScanReading(scanPhotoDir(context), if (cameraPhoto) photoUri.lastPathSegment else null, json, System.currentTimeMillis())
        } catch (error: Exception) {
            // The reading is a field-debugging aid: full or unmounted storage must not fail the scan.
            Log.w("ScanReading", "reading not saved", error)
        }
    }
}

/** Keeps the scan the shopper just added, with its [review] ([saveScanHistory]); a failure must not stop the adding. */
suspend fun keepScan(context: Context, photo: Bitmap, reading: PhotoReading, review: JSONArray) = withContext(Dispatchers.IO) {
    try {
        // At the size it was read, so that the recorded places fit it.
        val jpeg = ByteArrayOutputStream().use { out ->
            photo.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
        saveScanHistory(scanHistoryDir(context), jpeg, reading.json.put("review", review).toString(), System.currentTimeMillis())
    } catch (error: Exception) {
        Log.w("ScanReading", "scan not kept", error)
    }
}

/** The photo as a JPEG for a better scan, scaled to [UPLOAD_SIDE] at most. */
suspend fun uploadJpeg(photo: Bitmap): ByteArray = withContext(Dispatchers.Default) {
    val longest = max(photo.width, photo.height)
    val scaled = if (longest > UPLOAD_SIDE) {
        val scale = UPLOAD_SIDE.toFloat() / longest
        Bitmap.createScaledBitmap(photo, (photo.width * scale).roundToInt(), (photo.height * scale).roundToInt(), true)
    } else {
        photo
    }
    ByteArrayOutputStream().use { out ->
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        out.toByteArray()
    }
}
