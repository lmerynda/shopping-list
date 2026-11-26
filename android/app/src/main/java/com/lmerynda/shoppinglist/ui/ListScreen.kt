package com.lmerynda.shoppinglist.ui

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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lmerynda.shoppinglist.db.ItemEntity
import com.lmerynda.shoppinglist.domain.Suggestion
import com.lmerynda.shoppinglist.domain.categoryLabel
import com.lmerynda.shoppinglist.domain.validItemName

@Composable
fun ListScreen(
    state: ListState,
    query: String,
    suggestions: List<Suggestion>,
    onQueryChange: (String) -> Unit,
    onAdd: (String) -> Unit,
    onMarkBought: (String) -> Unit,
    onReAdd: (String) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onGone: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    LaunchedEffect(state is ListState.Gone) { if (state is ListState.Gone) onGone() }
    val loaded = state as? ListState.Loaded
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var checkedOpen by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(
            title = loaded?.list?.name ?: "",
            subtitle = loaded?.let { if (it.mine) "${it.active.size} items left" else "Shared by ${it.list.ownerName ?: ""}" },
            navigation = { BackButton(onBack) },
            actions = {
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
                            text = { Text("Settings") },
                            leadingIcon = { Icon(AppIcons.Settings, null) },
                            onClick = { menuOpen = false; onOpenSettings() },
                            modifier = Modifier.testTag("menu_settings"),
                        )
                        if (loaded?.mine == true) {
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
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
            if (loaded != null) {
                if (loaded.active.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(AppIcons.Check, "All clear", "Nothing here yet.", Modifier.padding(vertical = 80.dp, horizontal = 24.dp))
                    }
                } else {
                    item(key = "active") { ItemCard(loaded.active, completed = false, onAction = onMarkBought) }
                }
                if (loaded.completed.isNotEmpty()) {
                    item(key = "checked") {
                        CheckedToggle(loaded.completed.size, checkedOpen) { checkedOpen = !checkedOpen }
                    }
                    if (checkedOpen) {
                        item(key = "checked_items") { ItemCard(loaded.completed, completed = true, onAction = onReAdd) }
                    }
                }
            }
        }
        Composer(query, suggestions, onQueryChange, onAdd)
    }

    if (confirmDelete && loaded != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            modifier = Modifier.exposeTestTags(),
            title = { Text("Delete “${loaded.list.name}”?") },
            text = { Text("This list and every item in it will be permanently deleted.") },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }, modifier = Modifier.testTag("cancel")) { Text("Cancel", fontWeight = FontWeight.Bold) }
            },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = false; onDelete() },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.testTag("confirm_delete"),
                ) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
        )
    }
}

@Composable
private fun ItemCard(items: List<ItemEntity>, completed: Boolean, onAction: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .alpha(if (completed) .72f else 1f),
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ItemRow(item, completed, onAction)
        }
    }
}

@Composable
private fun ItemRow(item: ItemEntity, completed: Boolean, onAction: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
            .testTag(if (completed) "checked_${item.name}" else "item_${item.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TonalIcon(AppIcons.category(item.categoryKey), iconSize = 21, contentDescription = categoryLabel(item.categoryKey))
        Text(
            item.name,
            Modifier.weight(1f),
            fontWeight = if (completed) FontWeight.Medium else FontWeight.Bold,
            textDecoration = if (completed) TextDecoration.LineThrough else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(
            onClick = { onAction(item.id) },
            modifier = Modifier.testTag(if (completed) "readd_${item.name}" else "bought_${item.name}"),
        ) {
            Icon(
                if (completed) AppIcons.Refresh else AppIcons.Check,
                contentDescription = if (completed) "Re-add" else "Mark bought",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(27.dp)
                    .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .padding(4.dp),
            )
        }
    }
}

@Composable
private fun CheckedToggle(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onToggle)
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = 12.dp)
            .testTag("checked_toggle"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(AppIcons.Check, null, tint = color)
        Text("Checked", Modifier.padding(start = 10.dp, end = 10.dp), color = color, fontWeight = FontWeight.Bold)
        Box(
            Modifier
                .defaultMinSize(minWidth = 24.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) { Text("$count", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color) }
        Box(Modifier.weight(1f))
        Icon(if (open) AppIcons.ChevronUp else AppIcons.ChevronDown, null, tint = color)
    }
}

/** `.item-composer`: suggestion chips over the rounded add bar. The IME inset keeps it above the keyboard. */
@Composable
private fun Composer(query: String, suggestions: List<Suggestion>, onQueryChange: (String) -> Unit, onAdd: (String) -> Unit) {
    val canAdd = validItemName(query) != null
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (suggestions.isNotEmpty()) {
                // A keyed LazyRow keeps the first visible chip in view when the ranking changes, which hid the new
                // best suggestions off to the left after a chip tap. New suggestions always start at the best one.
                val chipsState = rememberLazyListState()
                LaunchedEffect(suggestions) { chipsState.scrollToItem(0) }
                LazyRow(state = chipsState, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("suggestions")) {
                    items(suggestions, key = { "${it.source}-${it.normalizedName}" }) { suggestion ->
                        Box(
                            Modifier
                                .height(36.dp)
                                .widthIn(max = 160.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .clickable { onAdd(suggestion.name) }
                                .padding(horizontal = 16.dp)
                                .testTag("suggestion_${suggestion.name}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(suggestion.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 58.dp)
                    .clip(RoundedCornerShape(29.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(start = 16.dp, end = 7.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(AppIcons.Add, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (canAdd) onAdd(query) }),
                    modifier = Modifier.weight(1f).testTag("add_item_field"),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("Add item", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
                            inner()
                        }
                    },
                )
                Box(
                    Modifier
                        .size(42.dp)
                        .alpha(if (canAdd) 1f else .45f)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(enabled = canAdd, onClickLabel = "Add item") { onAdd(query) }
                        .testTag("add_item_submit"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.Send, contentDescription = "Add item", tint = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
    }
}
