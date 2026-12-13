package com.lmerynda.shoppinglist.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lmerynda.shoppinglist.db.ItemEntity
import com.lmerynda.shoppinglist.domain.Suggestion
import com.lmerynda.shoppinglist.domain.ITEM_NAME_MAX
import com.lmerynda.shoppinglist.domain.validItemName
import com.lmerynda.shoppinglist.scan.scanPhotoDir
import com.lmerynda.shoppinglist.sync.SyncEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

@Composable
fun ListScreen(
    state: ListState,
    query: String,
    suggestions: List<Suggestion>,
    sync: SyncStatus,
    messages: Flow<ListMessage>,
    onQueryChange: (String) -> Unit,
    onAdd: (String) -> Unit,
    onMarkBought: (ItemEntity) -> Unit,
    onReAdd: (String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onGone: (deletedHere: Boolean, name: String?) -> Unit,
    onSignIn: () -> Unit,
    /** A photo to scan for items was taken or picked (its content URI). */
    onScanPhoto: (String) -> Unit,
) {
    val loaded = state as? ListState.Loaded
    var lastName by remember { mutableStateOf<String?>(null) }
    if (loaded != null) lastName = loaded.list.name
    var deletedHere by remember { mutableStateOf(false) }
    LaunchedEffect(state is ListState.Gone) { if (state is ListState.Gone) onGone(deletedHere, lastName) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var checkedOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(messages) {
        // collectLatest: a new message cancels the one on screen, so Undo always means the last action.
        messages.collectLatest { message ->
            val result = snackbar.showSnackbar(
                message.text,
                actionLabel = if (message.undoItemId != null) "Undo" else null,
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed && message.undoItemId != null) onReAdd(message.undoItemId)
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(
            title = loaded?.list?.name ?: "",
            subtitle = loaded?.let { listSubtitle(it) },
            navigation = { BackButton(onBack) },
            actions = {
                if (loaded != null) ScanButton(onScanPhoto)
                // The only list action is deleting, which only the owner may do.
                if (loaded?.mine == true) {
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("menu")) {
                            Icon(AppIcons.More, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            modifier = Modifier.exposeTestTags().widthIn(min = 190.dp),
                        ) {
                            DropdownMenuItem(
                                text = { Text("Delete list", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(AppIcons.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; confirmDelete = true },
                                modifier = Modifier.testTag("delete_list"),
                            )
                        }
                    }
                }
            },
        )
        SyncStatusLine(sync, onSignIn)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                if (loaded != null) {
                    // One answer for both sections, so text starts at the same place in To buy and Checked.
                    val tiles = (loaded.active + loaded.completed).any { AppIcons.forItem(it.normalizedName, it.categoryKey) != null }
                    if (loaded.active.isEmpty()) {
                        item(key = "empty") {
                            if (loaded.completed.isEmpty()) {
                                // Near the bottom, next to the composer it points at.
                                Box(Modifier.animateItem().fillParentMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                                    EmptyState(AppIcons.Basket, "Add your first item", "Type below or tap a suggestion.", Modifier.padding(bottom = 32.dp, start = 24.dp, end = 24.dp))
                                }
                            } else {
                                EmptyState(AppIcons.Check, "Everything's checked off", "Re-add anything from Checked below.", Modifier.animateItem().padding(vertical = 24.dp, horizontal = 24.dp))
                            }
                        }
                    }
                    itemsIndexed(loaded.active, completed = false, tiles = tiles, onToggle = onMarkBought)
                    if (loaded.completed.isNotEmpty()) {
                        item(key = "checked") {
                            CheckedToggle(loaded.completed.size, checkedOpen, Modifier.animateItem()) { checkedOpen = !checkedOpen }
                        }
                        if (checkedOpen) {
                            itemsIndexed(
                                loaded.completed, completed = true,
                                tiles = tiles, onToggle = { onReAdd(it.id) },
                            )
                        }
                    }
                }
            }
        }
        // In the column, not over the list: while it shows, the list gives it room instead of hiding rows under it.
        // Snackbar adds its own 12dp, so 4dp here puts its edges on the cards' 16dp gutter.
        SnackbarHost(snackbar, Modifier.padding(horizontal = 4.dp).testTag("snackbar")) { data ->
            Snackbar(data, shape = RoundedCornerShape(16.dp))
        }
        Composer(query, suggestions, enabled = loaded != null, onQueryChange, onAdd)
    }

    if (confirmDelete && loaded != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            modifier = Modifier.exposeTestTags(),
            title = { Text("Delete “${loaded.list.name}”?") },
            text = {
                val others = SyncEngine.parseEmails(loaded.list.sharedWith).size
                Text(
                    if (others == 0) "This list and every item in it will be permanently deleted."
                    else "This list and every item in it will be permanently deleted, for you and the ${plural(others, "person", "people")} you share it with.",
                )
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, modifier = Modifier.testTag("cancel")) { Text("Cancel") }
            },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = false; deletedHere = true; onDelete() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.testTag("confirm_delete"),
                ) { Text("Delete") }
            },
        )
    }
}

/** Scan a written list: take a photo with the camera app, or pick one from the phone's photos. */
@Composable
private fun ScanButton(onScanPhoto: (String) -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    // Where the camera app writes the photo; kept across a rotation while the camera is open.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pending
        pending = null
        if (saved && uri != null) onScanPhoto(uri)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onScanPhoto(uri.toString())
    }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("scan")) {
            Icon(AppIcons.Camera, contentDescription = "Scan a list from a photo")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.exposeTestTags().widthIn(min = 190.dp)) {
            DropdownMenuItem(
                text = { Text("Take a photo") },
                leadingIcon = { Icon(AppIcons.Camera, null) },
                onClick = {
                    open = false
                    // One photo at a time: an earlier one was read into memory already.
                    val dir = scanPhotoDir(context).apply { deleteRecursively(); mkdirs() }
                    val file = File(dir, "scan-${System.currentTimeMillis()}.jpg")
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".scans", file)
                    pending = uri.toString()
                    camera.launch(uri)
                },
                modifier = Modifier.testTag("scan_camera"),
            )
            DropdownMenuItem(
                text = { Text("Choose a photo") },
                leadingIcon = { Icon(AppIcons.Image, null) },
                onClick = {
                    open = false
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.testTag("scan_pick"),
            )
        }
    }
}

/** "3 to buy", "All checked" (only once something was bought), and whose list it is when it isn't mine. */
private fun listSubtitle(loaded: ListState.Loaded): String? {
    val left = when {
        loaded.active.isNotEmpty() -> "${loaded.active.size} to buy"
        loaded.completed.isNotEmpty() -> "All checked"
        else -> null
    }
    val owner = if (loaded.mine) sharedWithLabel(SyncEngine.parseEmails(loaded.list.sharedWith), short = true) else "Shared by ${loaded.list.ownerName ?: "someone"}"
    return listOfNotNull(left, owner).joinToString(" · ").ifEmpty { null }
}

/**
 * One lazy item per row, so rows animate in and out on their own. Together they look like one rounded card: the first
 * row rounds the top corners, the last the bottom ones. [tiles]: whether any row of this section has a category tile;
 * a section with none starts its text at the card edge instead of beside an empty column.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsIndexed(
    items: List<ItemEntity>,
    completed: Boolean,
    tiles: Boolean,
    onToggle: (ItemEntity) -> Unit,
) {
    items.forEachIndexed { index, item ->
        item(key = (if (completed) "c-" else "a-") + item.id) {
            val top = if (index == 0) 20.dp else 0.dp
            val bottom = if (index == items.lastIndex) 20.dp else 0.dp
            Column(
                Modifier
                    .animateItem()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                if (index > 0) HorizontalDivider(Modifier.padding(start = if (tiles) 64.dp else 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                ItemRow(item, completed, tiles, onToggle)
            }
        }
    }
}

/** The whole row ticks the item off (or re-adds it): an empty ring while it's to buy, a filled check once bought. */
@Composable
private fun ItemRow(item: ItemEntity, completed: Boolean, tiles: Boolean, onToggle: (ItemEntity) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            // toggleable: screen readers get a real checked state, not only a description.
            .toggleable(value = completed, role = Role.Checkbox) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onToggle(item)
            }
            .semantics(mergeDescendants = true) { stateDescription = if (completed) "Checked" else "To buy" }
            .defaultMinSize(minHeight = 64.dp)
            .padding(start = if (tiles) 12.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
            .testTag(if (completed) "checked_${item.name}" else "item_${item.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // "Other" items (and names the categories don't know, such as non-English ones) get no tile, not a repeated
        // placeholder: in a section with tiles their text keeps the column, in one without the column goes.
        val category = AppIcons.forItem(item.normalizedName, item.categoryKey)
        if (category != null) TonalIcon(category, iconSize = 21, neutral = completed) else if (tiles) Box(Modifier.size(40.dp))
        Text(
            item.name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (completed) FontWeight.Normal else FontWeight.SemiBold,
            color = if (completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (completed) TextDecoration.LineThrough else null,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .then(
                    if (completed) Modifier.background(MaterialTheme.colorScheme.primary)
                    else Modifier.border(2.dp, MaterialTheme.colorScheme.outline, CircleShape),
                )
                .testTag(if (completed) "readd_${item.name}" else "bought_${item.name}"),
            contentAlignment = Alignment.Center,
        ) {
            if (completed) Icon(AppIcons.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun CheckedToggle(count: Int, open: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    Row(
        modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClickLabel = if (open) "Hide checked items" else "Show checked items", onClick = onToggle)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                stateDescription = if (open) "Expanded" else "Collapsed"
            }
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = 12.dp)
            .testTag("checked_toggle"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Text("Checked", Modifier.padding(end = 10.dp), color = color, style = MaterialTheme.typography.titleMedium)
        Box(
            Modifier
                .defaultMinSize(minWidth = 24.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) { Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color) }
        Box(Modifier.weight(1f))
        Icon(if (open) AppIcons.ChevronUp else AppIcons.ChevronDown, null, tint = color)
    }
}

/** `.item-composer`: suggestion chips over the rounded add bar. The IME inset keeps it above the keyboard. */
@Composable
private fun Composer(
    query: String,
    suggestions: List<Suggestion>,
    enabled: Boolean,
    onQueryChange: (String) -> Unit,
    onAdd: (String) -> Unit,
) {
    val canAdd = enabled && validItemName(query) != null
    val over = query.trim().length - ITEM_NAME_MAX
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (over > 0) {
                Text(
                    "Too long: shorten it by ${plural(over, "character", "characters")}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("item_too_long"),
                )
            }
            AnimatedVisibility(visible = enabled && suggestions.isNotEmpty()) {
                // A keyed LazyRow keeps the first visible chip in view when the ranking changes, which hid the new
                // best suggestions off to the left after a chip tap. New suggestions always start at the best one.
                val chipsState = rememberLazyListState()
                LaunchedEffect(suggestions) { chipsState.scrollToItem(0) }
                // Edge to edge: chips scroll off the screen edge instead of being cut at the gutter.
                LazyRow(
                    state = chipsState,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.testTag("suggestions"),
                ) {
                    items(suggestions, key = { "${it.source}-${it.normalizedName}" }) { suggestion ->
                        // 40dp chip inside a 48dp touch target.
                        Box(
                            Modifier
                                .minimumInteractiveComponentSize()
                                .clickable(onClickLabel = "Add ${suggestion.name}", role = Role.Button) { onAdd(suggestion.name) }
                                .testTag("suggestion_${suggestion.name}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                Modifier
                                    .height(40.dp)
                                    .widthIn(max = 180.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(suggestion.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
            Row(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 58.dp)
                    .clip(RoundedCornerShape(29.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(start = 20.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (canAdd) onAdd(query) }),
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Add an item" }.testTag("add_item_field"),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            // The field itself is labelled "Add an item"; the placeholder isn't announced again.
                            if (query.isEmpty()) {
                                Text(
                                    "Add an item", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.clearAndSetSemantics {},
                                )
                            }
                            inner()
                        }
                    },
                )
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (canAdd) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable(enabled = canAdd, role = Role.Button) { onAdd(query) }
                        .testTag("add_item_submit"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        AppIcons.ArrowUp, contentDescription = "Add item",
                        tint = if (canAdd) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    )
                }
            }
        }
    }
}
