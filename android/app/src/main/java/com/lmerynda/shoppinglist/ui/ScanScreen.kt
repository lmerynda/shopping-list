package com.lmerynda.shoppinglist.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import com.lmerynda.shoppinglist.BuildConfig
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lmerynda.shoppinglist.db.Repository
import com.lmerynda.shoppinglist.domain.ITEM_NAME_MAX
import com.lmerynda.shoppinglist.domain.SCAN_QUANTITY_MAX
import com.lmerynda.shoppinglist.domain.ScanCandidate
import com.lmerynda.shoppinglist.domain.ScanCheck
import com.lmerynda.shoppinglist.domain.ScanVocabulary
import com.lmerynda.shoppinglist.domain.ScannedItem
import com.lmerynda.shoppinglist.domain.checkScannedItems
import com.lmerynda.shoppinglist.domain.cleanScannedLines
import com.lmerynda.shoppinglist.domain.listName
import com.lmerynda.shoppinglist.domain.scanOwnItems
import com.lmerynda.shoppinglist.domain.validItemName
import com.lmerynda.shoppinglist.scan.loadPhoto
import com.lmerynda.shoppinglist.scan.TextReaderUnavailable
import com.lmerynda.shoppinglist.scan.readLines
import com.lmerynda.shoppinglist.scan.uploadJpeg
import com.lmerynda.shoppinglist.sync.HttpError
import com.lmerynda.shoppinglist.sync.SyncEngine
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A candidate on the review screen; [key] keeps a row's identity while its name is edited. [check]: whether the name
 * was a known word, corrected to one, or is unsure; editing the name counts as checking it.
 */
data class ReviewItem(val key: Long, val name: String, val quantity: Int, val check: ScanCheck) {
    val valid: Boolean get() = validItemName(ScannedItem(name.trim(), quantity).listName()) != null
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
                show(checkScannedItems(cleanScannedLines(readLines(app, photo, Uri.parse(photoUri))), vocabulary), ScanSource.PHONE)
            } catch (error: TextReaderUnavailable) {
                _state.update { it.copy(phase = ScanPhase.Failed("The text reader is still downloading. Stay online and try again in a minute.")) }
            } catch (error: Exception) {
                _state.update { it.copy(phase = ScanPhase.Failed("The text on this photo couldn't be read.")) }
            }
        }
    }

    private fun show(items: List<ScanCandidate>, source: ScanSource) {
        _state.update { state ->
            state.copy(phase = ScanPhase.Ready, source = source, items = items.map { ReviewItem(nextKey++, it.item.name, it.item.quantity, it.check) })
        }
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
                    show(items.map { ScanCandidate(it, ScanCheck.Known) }, ScanSource.CLAUDE)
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
        val items = _state.value.items.filter { it.valid }
        if (items.isEmpty() || _state.value.phase != ScanPhase.Ready) return
        _state.update { it.copy(phase = ScanPhase.Adding) }
        viewModelScope.launch {
            for (item in items) repository.addItem(listId, ScannedItem(item.name.trim(), item.quantity).listName())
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
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
        state.photo?.let { photo ->
            item(key = "photo") {
                Image(
                    photo.asImageBitmap(), contentDescription = "The scanned photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(20.dp)).testTag("scan_photo"),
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
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                ReviewRow(index, item, onRename, onQuantity, onRemove)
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

@Composable
private fun ReviewRow(index: Int, item: ReviewItem, onRename: (Long, String) -> Unit, onQuantity: (Long, Int) -> Unit, onRemove: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 60.dp).padding(start = 16.dp, end = 4.dp).testTag("scan_row_$index"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicTextField(
                value = item.name,
                onValueChange = { onRename(item.key, it) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Item name" }.testTag("scan_name_$index"),
                decorationBox = { inner ->
                    Box {
                        if (item.name.isEmpty()) Text("Item name", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        IconButton(onClick = { onQuantity(item.key, item.quantity - 1) }, enabled = item.quantity > 1, modifier = Modifier.testTag("scan_less_$index")) {
            Icon(AppIcons.Minus, contentDescription = "One fewer")
        }
        Text(
            "${item.quantity}", modifier = Modifier.width(28.dp).testTag("scan_qty_$index"),
            style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        IconButton(onClick = { onQuantity(item.key, item.quantity + 1) }, enabled = item.quantity < SCAN_QUANTITY_MAX, modifier = Modifier.testTag("scan_more_$index")) {
            Icon(AppIcons.Add, contentDescription = "One more")
        }
        IconButton(onClick = { onRemove(item.key) }, modifier = Modifier.testTag("scan_remove_$index")) {
            Icon(AppIcons.Close, contentDescription = "Remove ${item.name}", modifier = Modifier.size(20.dp))
        }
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
