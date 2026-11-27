package com.lmerynda.shoppinglist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lmerynda.shoppinglist.db.ListSummary
import com.lmerynda.shoppinglist.domain.LIST_NAME_MAX
import com.lmerynda.shoppinglist.domain.validListName
import com.lmerynda.shoppinglist.sync.SyncEngine

@Composable
fun HomeScreen(
    state: HomeState,
    message: String?,
    onMessageShown: () -> Unit,
    onOpenList: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onSignIn: () -> Unit,
    sharingCheck: HomeViewModel.SharingCheck,
    onCreateList: (name: String, shareEmails: List<String>) -> Unit,
    onNewListOpened: () -> Unit,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        if (message != null) {
            // Show first, then acknowledge: clearing the message first changed this effect's key and cancelled it.
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxSize()) {
            AppTopBar(
                title = "Groceries",
                large = true,
                // With one list its row already says it; the total helps once there are several.
                subtitle = if (state.lists.size > 1 && state.itemsToBuy > 0) "${plural(state.itemsToBuy, "item", "items")} to buy across your lists" else null,
                actions = { AvatarButton(state.accountUserId?.let { state.displayName }, attention = state.sync.sessionLost, onOpenSettings) },
            )
            SyncStatusLine(state.sync, onSignIn)
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
            ) {
                if (state.loaded && state.lists.isEmpty()) {
                    EmptyState(AppIcons.ListIcon, "No lists yet", "Create a list and start adding what you need.", Modifier.padding(top = 96.dp, start = 24.dp, end = 24.dp))
                    Button(
                        onClick = { creating = true; onNewListOpened() },
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 20.dp).testTag("new_list_empty"),
                    ) { Text("New list") }
                } else if (state.loaded) {
                    Overline("Your lists", Modifier.padding(start = 4.dp, bottom = 12.dp))
                    Column(Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                        state.lists.forEachIndexed { index, list ->
                            if (index > 0) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            ListRow(list, state.accountUserId) { onOpenList(list.id) }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { creating = true; onNewListOpened() },
            icon = { Icon(AppIcons.Add, null) },
            text = { Text("New list", style = MaterialTheme.typography.labelLarge) },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(20.dp)
                .testTag("new_list"),
        )
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 88.dp, start = 12.dp, end = 12.dp).testTag("snackbar"),
        ) { data -> Snackbar(data, shape = RoundedCornerShape(16.dp)) }
    }
    if (creating) {
        val audience = if (state.accountUserId != null) state.shareEmails else emptyList()
        val checking = sharingCheck == HomeViewModel.SharingCheck.CHECKING
        CreateListDialog(
            sharing = when {
                checking -> "Checking who will see it…"
                state.accountUserId == null -> "Kept on this phone. Sign in to share lists."
                audience.isEmpty() -> "Only you will see it."
                // Everyone by name: a count would hide who a substitution added or removed.
                else -> "Shared with ${audience.joinToString(", ")}"
            },
            note = if (sharingCheck == HomeViewModel.SharingCheck.SAVED && state.accountUserId != null) "Using this phone's saved sharing settings." else null,
            shared = !checking && audience.isNotEmpty(),
            ready = !checking,
            onDismiss = { creating = false },
            // Exactly the people the dialog named when Create was tapped.
            onCreate = { name -> creating = false; onCreateList(name, audience) },
        )
    }
}

/** Initial of the display name when signed in, else a person icon; a red dot when sync needs the user. */
@Composable
private fun AvatarButton(displayName: String?, attention: Boolean, onClick: () -> Unit) {
    // A plain 48dp target rather than an IconButton, which clips its content to a circle and cut the dot off.
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = "Open settings", role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (attention) "Settings, sync paused" else "Settings" }
            .testTag("settings"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                val initial = displayName?.trim()?.firstOrNull()?.uppercase()
                if (initial != null) {
                    Text(initial, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                } else {
                    Icon(AppIcons.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            if (attention) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        // Inside the 48dp target's round clip (its corner is outside it), on the avatar's rim.
                        .padding(top = 5.dp, end = 5.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error)
                        .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
        }
    }
}

/** "Shared by Ana · 3 to buy · 1 checked"; a list of mine says only its counts. */
private fun listRowDetail(list: ListSummary, shared: Boolean): String {
    val parts = buildList {
        // Counts first: they are what a shopper looks for, and a long address must not push them out of the line.
        if (list.activeCount > 0) add("${list.activeCount} to buy")
        if (list.completedCount > 0) add("${list.completedCount} checked")
        if (list.activeCount == 0 && list.completedCount == 0) add("Empty")
        if (shared) add("Shared by ${list.ownerName ?: "someone"}")
        else sharedWithLabel(SyncEngine.parseEmails(list.sharedWith), short = true)?.let(::add)
    }
    return parts.joinToString(" · ")
}

@Composable
private fun ListRow(list: ListSummary, accountUserId: Long?, onClick: () -> Unit) {
    val shared = list.ownerId != null && list.ownerId != accountUserId
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 76.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("list_row_${list.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Group whenever other people see the list: theirs shared with me, or mine shared with them.
        TonalIcon(if (shared || SyncEngine.parseEmails(list.sharedWith).isNotEmpty()) AppIcons.Group else AppIcons.ListIcon)
        Column(Modifier.weight(1f)) {
            Text(list.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listRowDetail(list, shared),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("list_detail_${list.name}"),
            )
        }
        Icon(AppIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CreateListDialog(sharing: String, note: String?, shared: Boolean, ready: Boolean, onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    // Typing goes on while the audience is checked; Create waits for it.
    val valid = validListName(name) != null && ready
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.exposeTestTags(),
        title = { Text("New list") },
        text = {
            // Scrolls when many people are named, with the keyboard up; Cancel and Create stay put.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("List name") },
                isError = name.trim().length > LIST_NAME_MAX,
                supportingText = (name.trim().length - LIST_NAME_MAX).takeIf { it > 0 }?.let { over ->
                    { Text("Too long: shorten it by ${plural(over, "character", "characters")}.", modifier = Modifier.testTag("list_name_too_long")) }
                },
                placeholder = { Text("Weekend shop") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onCreate(name) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("list_name"),
            )
            // Who will see it, decided now (default sharing in Settings): a privacy choice made visible.
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (shared) AppIcons.Group else AppIcons.Person, null, Modifier.padding(top = 2.dp).size(18.dp),
                    tint = if (shared) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    sharing, style = MaterialTheme.typography.bodyMedium,
                    color = if (shared) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("new_list_sharing"),
                )
            }
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("new_list_sharing_note"))
            }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("cancel")) { Text("Cancel") } },
        confirmButton = {
            Button(onClick = { onCreate(name) }, enabled = valid, modifier = Modifier.testTag("create_list")) {
                Text("Create list")
            }
        },
    )
}
