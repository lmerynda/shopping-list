package com.lmerynda.shoppinglist.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import com.lmerynda.shoppinglist.BuildConfig
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lmerynda.shoppinglist.db.Repository
import com.lmerynda.shoppinglist.domain.ITEM_NAME_MAX
import com.lmerynda.shoppinglist.domain.LineBox
import com.lmerynda.shoppinglist.domain.SCAN_QUANTITY_MAX
import com.lmerynda.shoppinglist.domain.ScanCandidate
import com.lmerynda.shoppinglist.domain.ScanCheck
import com.lmerynda.shoppinglist.domain.ScanRow
import com.lmerynda.shoppinglist.domain.ScanVocabulary
import com.lmerynda.shoppinglist.domain.ScannedItem
import com.lmerynda.shoppinglist.domain.listName
import com.lmerynda.shoppinglist.domain.scanOwnItems
import com.lmerynda.shoppinglist.domain.scanRows
import com.lmerynda.shoppinglist.domain.validItemName
import com.lmerynda.shoppinglist.scan.PhotoReading
import com.lmerynda.shoppinglist.scan.keepScan
import com.lmerynda.shoppinglist.scan.loadPhoto
import com.lmerynda.shoppinglist.scan.TextReaderUnavailable
import com.lmerynda.shoppinglist.scan.readPhoto
import com.lmerynda.shoppinglist.scan.recordReading
import com.lmerynda.shoppinglist.scan.uploadJpeg
import com.lmerynda.shoppinglist.sync.HttpError
import com.lmerynda.shoppinglist.sync.SyncEngine
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * A candidate on the review screen; [key] keeps a row's identity while its name is edited. [check]: whether the name
 * was a known word, corrected to one, or is unsure; editing the name counts as checking it. [strip]: its piece of the
 * photo, when there is one. [unread]: a spot where the phone read nothing, for the shopper to type into. [row]: which
 * of the rows the phone's reading opened with this is; null for a line the shopper added.
 */
data class ReviewItem(
    val key: Long,
    val name: String,
    val quantity: Int,
    val check: ScanCheck,
    val strip: LineBox? = null,
    val unread: Boolean = false,
    val row: Int? = null,
) {
    val valid: Boolean get() = validItemName(ScannedItem(name.trim(), quantity).listName()) != null

    /** An unread spot nobody has typed into yet; it is never added. */
    val open: Boolean get() = unread && name.isBlank()
}

/** Who read the photo. */
enum class ScanSource(val label: String) { PHONE("Read on this phone"), CLAUDE("Read by Claude") }

/** The better scan: Claude on the server reads the same photo, for handwriting the phone misreads. */
sealed interface BetterScan {
    /** Not signed in (or sync paused): the server serves accounts only. */
    data object SignedOut : BetterScan
    data object Offered : BetterScan
    data object Running : BetterScan
    data class Failed(val message: String) : BetterScan
    data object Done : BetterScan
}

sealed interface ScanPhase {
    data object Reading : ScanPhase
    data object Ready : ScanPhase
    data class Failed(val message: String) : ScanPhase
    data object Adding : ScanPhase
    /** The items are on the list: the screen closes. */
    data object Added : ScanPhase
}

data class ScanState(
    val phase: ScanPhase = ScanPhase.Reading,
    val photo: Bitmap? = null,
    val items: List<ReviewItem> = emptyList(),
    val source: ScanSource = ScanSource.PHONE,
    val better: BetterScan = BetterScan.SignedOut,
    /** Off ([BuildConfig.BETTER_SCAN]) until the server has a Claude key: the review screen then offers no better scan. */
    val betterScanEnabled: Boolean = BuildConfig.BETTER_SCAN,
) {
    val addable: Int get() = items.count { it.valid }
    val openSpots: Int get() = items.count { it.open }

    /** Asks the shopper to compare with the list, and says where nothing was read; null when there is nothing to ask about. */
    val question: String?
        get() {
            if (addable + openSpots == 0) return null
            val spots = if (openSpots == 0) "" else ", ${plural(openSpots, "spot", "spots")} not read"
            return "${plural(addable, "item", "items")}$spots. Is that all?"
        }

    /**
     * The review as it is added, kept beside the recorded rows so that the two tell what the phone got wrong: each
     * item with the [ReviewItem.row] it came from (none: the phone missed it), and the spots left "unfilled". A row
     * that isn't here was removed.
     */
    fun reviewJson(): JSONArray = JSONArray(
        items.filter { it.valid || it.open }.map { item ->
            val json = JSONObject()
            item.row?.let { json.put("row", it) }
            if (item.open) json.put("unfilled", true) else json.put("name", item.name.trim()).put("quantity", item.quantity)
        },
    )

    /** The better-scan card shows until Claude's items replace the phone's. */
    val offersBetterScan: Boolean get() = betterScanEnabled && better != BetterScan.Done
}

/** Reads one photo into candidate items, lets the shopper fix them, then adds them to the list. */
class ScanViewModel(
    private val app: Application,
    private val repository: Repository,
    private val sync: SyncEngine,
    private val listId: String,
    photoUri: String,
) : ViewModel() {
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state
    private var nextKey = 0L
    private var reading: PhotoReading? = null

    init {
        if (_state.value.betterScanEnabled) viewModelScope.launch {
            combine(repository.accountUserId, repository.sessionLost) { userId, lost -> userId != null && !lost }.collect { usable ->
                _state.update { state ->
                    state.copy(
                        better = when {
                            !usable -> BetterScan.SignedOut
                            state.better == BetterScan.SignedOut -> BetterScan.Offered
                            else -> state.better
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            val photo = try {
                loadPhoto(app, Uri.parse(photoUri))
            } catch (error: Exception) {
                _state.value = ScanState(ScanPhase.Failed("This photo couldn't be opened."))
                return@launch
            }
            _state.update { it.copy(photo = photo) }
            try {
                val vocabulary = ScanVocabulary(scanOwnItems(repository.dictionary.first(), repository.history.first()))
                val reading = readPhoto(app, photo).also { reading = it }
                val rows = scanRows(reading.lines, vocabulary, photo.width, photo.height)
                recordReading(app, Uri.parse(photoUri), reading, rows)
                show(rows, ScanSource.PHONE)
            } catch (error: TextReaderUnavailable) {
                _state.update { it.copy(phase = ScanPhase.Failed("The text reader is still downloading. Stay online and try again in a minute.")) }
            } catch (error: Exception) {
                _state.update { it.copy(phase = ScanPhase.Failed("The text on this photo couldn't be read.")) }
            }
        }
    }

    private fun show(rows: List<ScanRow>, source: ScanSource) {
        val items = rows.mapIndexed { index, row ->
            // Only the phone's rows are recorded.
            val recorded = index.takeIf { source == ScanSource.PHONE }
            when (row) {
                is ScanRow.Read ->
                    ReviewItem(nextKey++, row.candidate.item.name, row.candidate.item.quantity, row.candidate.check, row.strip, row = recorded)
                is ScanRow.Unread -> ReviewItem(nextKey++, "", 1, ScanCheck.Known, row.strip, unread = true, row = recorded)
            }
        }
        _state.update { it.copy(phase = ScanPhase.Ready, source = source, items = items) }
    }

    /** Sends the photo to the server for Claude to read; its items replace the phone's when it answers. */
    fun betterScan() {
        val photo = _state.value.photo ?: return
        if (!_state.value.offersBetterScan || _state.value.better == BetterScan.Running || _state.value.better == BetterScan.SignedOut) return
        _state.update { it.copy(better = BetterScan.Running) }
        viewModelScope.launch {
            val outcome: BetterScan = try {
                val items = sync.scanPhoto(uploadJpeg(photo))
                if (items == null) {
                    BetterScan.SignedOut
                } else {
                    show(items.map { ScanRow.Read(ScanCandidate(it, ScanCheck.Known), strip = null) }, ScanSource.CLAUDE)
                    BetterScan.Done
                }
            } catch (refused: HttpError) {
                BetterScan.Failed(
                    when (refused.status) {
                        401 -> "Sign in again to use better scan."
                        413 -> "This photo is too large to send."
                        422 -> "Claude couldn't read this photo."
                        503 -> "Better scan isn't available on the server right now."
                        else -> "Better scan failed. Try again."
                    },
                )
            } catch (offline: IOException) {
                BetterScan.Failed("Couldn't reach the server. Check the connection and try again.")
            }
            _state.update { it.copy(better = outcome) }
        }
    }

    private fun edit(key: Long, change: (ReviewItem) -> ReviewItem) =
        _state.update { state -> state.copy(items = state.items.map { if (it.key == key) change(it) else it }) }

    fun rename(key: Long, name: String) = edit(key) { it.copy(name = name, check = ScanCheck.Known) }

    fun setQuantity(key: Long, quantity: Int) = edit(key) { it.copy(quantity = quantity.coerceIn(1, SCAN_QUANTITY_MAX)) }

    fun remove(key: Long) = _state.update { state -> state.copy(items = state.items.filterNot { it.key == key }) }

    fun addLine() = _state.update { state -> state.copy(items = state.items + ReviewItem(nextKey++, "", 1, ScanCheck.Known)) }

    /** Adds every valid row, top to bottom, as the composer would (a name already on the list isn't added twice). */
    fun addAll() {
        val added = _state.value
        val items = added.items.filter { it.valid }
        if (items.isEmpty() || added.phase != ScanPhase.Ready) return
        _state.update { it.copy(phase = ScanPhase.Adding) }
        viewModelScope.launch {
            for (item in items) repository.addItem(listId, ScannedItem(item.name.trim(), item.quantity).listName())
            val photo = added.photo
            val read = reading
            if (photo != null && read != null) keepScan(app, photo, read, added.reviewJson())
            _state.update { it.copy(phase = ScanPhase.Added) }
        }
    }
}

@Composable
fun ScanScreen(
    state: ScanState,
    onRename: (Long, String) -> Unit,
    onQuantity: (Long, Int) -> Unit,
    onRemove: (Long) -> Unit,
    onAddLine: () -> Unit,
    onAddAll: () -> Unit,
    onBetterScan: () -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(
            title = "Scanned items",
            subtitle = if (state.phase == ScanPhase.Ready) state.source.label else null,
            navigation = { BackButton(onBack) },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val phase = state.phase) {
                ScanPhase.Reading, ScanPhase.Adding, ScanPhase.Added -> Column(
                    Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(if (phase == ScanPhase.Reading) "Reading the photo…" else "Adding…", modifier = Modifier.testTag("scan_reading"))
                }
                is ScanPhase.Failed -> EmptyState(AppIcons.Image, "Couldn't read this photo", phase.message, Modifier.padding(24.dp).testTag("scan_failed"))
                ScanPhase.Ready -> ReviewList(state, onRename, onQuantity, onRemove, onAddLine, onBetterScan)
            }
        }
        if (state.phase == ScanPhase.Ready) {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
                Button(
                    onClick = onAddAll,
                    enabled = state.addable > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(16.dp)
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("scan_add"),
                ) { Text(if (state.addable == 0) "Nothing to add" else "Add ${plural(state.addable, "item", "items")}") }
            }
        }
    }
}

@Composable
private fun ReviewList(
    state: ScanState,
    onRename: (Long, String) -> Unit,
    onQuantity: (Long, Int) -> Unit,
    onRemove: (Long) -> Unit,
    onAddLine: () -> Unit,
    onBetterScan: () -> Unit,
) {
    val photo = remember(state.photo) { state.photo?.asImageBitmap() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        state.question?.let { question ->
            item(key = "question") {
                Text(
                    question, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("scan_question"),
                )
                Spacer(Modifier.height(12.dp))
            }
        }
        if (state.offersBetterScan) {
            item(key = "better") {
                BetterScanCard(state.better, onBetterScan)
                Spacer(Modifier.height(12.dp))
            }
        }
        if (state.items.isEmpty()) {
            item(key = "none") {
                EmptyState(AppIcons.ListIcon, "No items found", "Add them by hand below, or try a clearer photo.", Modifier.padding(vertical = 16.dp).testTag("scan_empty"))
            }
        }
        itemsIndexed(state.items, key = { _, item -> item.key }) { index, item ->
            val top = if (index == 0) 20.dp else 0.dp
            val bottom = if (index == state.items.lastIndex) 20.dp else 0.dp
            Column(
                Modifier
                    .animateItem()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
                    .background(if (item.open) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                ReviewRow(index, item, photo, onRename, onQuantity, onRemove)
            }
        }
        item(key = "add_line") {
            Row(
                Modifier
                    .padding(top = 8.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onAddLine)
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 12.dp)
                    .testTag("scan_add_line"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.Add, null, tint = MaterialTheme.colorScheme.primary)
                Text("Add a line", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** One row: beside its piece of the photo, when there is one, the name with its quantity below; without one, on one line. */
@Composable
private fun ReviewRow(
    index: Int,
    item: ReviewItem,
    photo: ImageBitmap?,
    onRename: (Long, String) -> Unit,
    onQuantity: (Long, Int) -> Unit,
    onRemove: (Long) -> Unit,
) {
    val strip = item.strip?.takeIf { photo != null }
    val controls = @Composable {
        if (!item.open) QuantityStepper(index, item, onQuantity)
        IconButton(onClick = { onRemove(item.key) }, modifier = Modifier.size(44.dp).testTag("scan_remove_$index")) {
            Icon(AppIcons.Close, contentDescription = if (item.open) "Nothing is written here" else "Remove ${item.name}", modifier = Modifier.size(20.dp))
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .padding(start = if (strip == null) 16.dp else 8.dp, end = 4.dp)
            .testTag(if (item.open) "scan_spot_$index" else "scan_row_$index"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (strip != null && photo != null) {
            PhotoStrip(photo, strip, if (item.unread) "Not read here" else "Read here", Modifier.weight(0.46f).padding(vertical = 8.dp).testTag("scan_strip_$index"))
            Spacer(Modifier.width(12.dp))
        }
        val below = strip != null && !item.open
        Column(Modifier.weight(0.54f)) {
            // The field keeps its place when a spot is typed into, and with it the focus.
            Row(verticalAlignment = Alignment.CenterVertically) {
                NameField(index, item, onRename, Modifier.weight(1f).padding(top = if (below) 8.dp else 0.dp))
                if (!below) controls()
            }
            if (below) Row(verticalAlignment = Alignment.CenterVertically) { controls() }
        }
    }
}

/** The piece of the photo a row stands for, as wide as given and as high as it needs. */
@Composable
private fun PhotoStrip(photo: ImageBitmap, strip: LineBox, description: String, modifier: Modifier) {
    Canvas(
        modifier.aspectRatio(strip.width.toFloat() / strip.height).clip(RoundedCornerShape(6.dp)).semantics { contentDescription = description },
    ) {
        drawImage(
            photo,
            srcOffset = IntOffset(strip.left, strip.top), srcSize = IntSize(strip.width, strip.height),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
        )
    }
}

@Composable
private fun NameField(index: Int, item: ReviewItem, onRename: (Long, String) -> Unit, modifier: Modifier) {
    Column(modifier) {
        BasicTextField(
            value = item.name,
            onValueChange = { onRename(item.key, it) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Item name" }.testTag("scan_name_$index"),
            decorationBox = { inner ->
                Box(Modifier.defaultMinSize(minHeight = if (item.open) 48.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
                    if (item.open) {
                        Text("Type it", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    } else if (item.name.isEmpty()) {
                        Text("Item name", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    inner()
                }
            },
        )
        when (val check = item.check) {
            is ScanCheck.Snapped -> Text(
                "Read as “${check.read}”", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("scan_snapped_$index"),
            )
            ScanCheck.Unsure -> Text(
                "? Unknown word: check it", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("scan_unsure_$index"),
            )
            ScanCheck.Known -> Unit
        }
        if (!item.valid && item.name.isNotBlank()) {
            Text("Too long: up to $ITEM_NAME_MAX characters", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun QuantityStepper(index: Int, item: ReviewItem, onQuantity: (Long, Int) -> Unit) {
    IconButton(onClick = { onQuantity(item.key, item.quantity - 1) }, enabled = item.quantity > 1, modifier = Modifier.size(44.dp).testTag("scan_less_$index")) {
        Icon(AppIcons.Minus, contentDescription = "One fewer")
    }
    Text(
        "${item.quantity}", modifier = Modifier.width(28.dp).testTag("scan_qty_$index"),
        style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    IconButton(onClick = { onQuantity(item.key, item.quantity + 1) }, enabled = item.quantity < SCAN_QUANTITY_MAX, modifier = Modifier.size(44.dp).testTag("scan_more_$index")) {
        Icon(AppIcons.Add, contentDescription = "One more")
    }
}

/** Offers Claude's reading of the photo, says it is running, or why it failed. */
@Composable
private fun BetterScanCard(better: BetterScan, onBetterScan: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)
            .testTag("scan_better_card"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val color = MaterialTheme.colorScheme.onSecondaryContainer
        Text(
            when (better) {
                BetterScan.SignedOut -> "Handwriting misread? Sign in to have Claude read this photo."
                BetterScan.Running -> "Claude is reading the photo…"
                is BetterScan.Failed -> better.message
                else -> "Handwriting misread? Claude can read this photo on the Groceries server."
            },
            Modifier.weight(1f).testTag("scan_better_text"),
            style = MaterialTheme.typography.bodyMedium,
            color = if (better is BetterScan.Failed) MaterialTheme.colorScheme.error else color,
        )
        when (better) {
            BetterScan.Running -> CircularProgressIndicator(Modifier.size(24.dp).padding(end = 8.dp), strokeWidth = 2.5.dp)
            BetterScan.Offered, is BetterScan.Failed -> androidx.compose.material3.TextButton(
                onClick = onBetterScan, modifier = Modifier.testTag("scan_better"),
            ) { Text(if (better is BetterScan.Failed) "Try again" else "Better scan") }
            else -> Unit
        }
    }
}
