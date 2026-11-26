package com.lmerynda.shoppinglist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lmerynda.shoppinglist.db.ListSummary
import com.lmerynda.shoppinglist.domain.validListName

@Composable
fun HomeScreen(state: HomeState, onOpenList: (String) -> Unit, onOpenSettings: () -> Unit, onCreateList: (String) -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxSize()) {
            AppTopBar(
                title = "Groceries",
                subtitle = "${state.itemsToBuy} items to buy",
                actions = { AvatarButton(state.accountUserId?.let { state.displayName }, onOpenSettings) },
            )
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 112.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Overline("Your lists")
                        Spacer(Modifier.height(4.dp))
                        Text("Ready to shop?", fontSize = 32.sp, lineHeight = 37.sp, fontWeight = FontWeight.Bold)
                    }
                    CountBadge(state.lists.size, Modifier.testTag("list_count"))
                }
                if (state.loaded && state.lists.isEmpty()) {
                    EmptyState(AppIcons.ListIcon, "No lists yet", "Create a list and start adding what you need.", Modifier.padding(vertical = 64.dp, horizontal = 24.dp))
                } else {
                    Column(Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                        state.lists.forEachIndexed { index, list ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            ListRow(list, state.accountUserId) { onOpenList(list.id) }
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { creating = true },
            icon = { Icon(AppIcons.Add, null) },
            text = { Text("New list", fontWeight = FontWeight.Bold) },
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(20.dp)
                .testTag("new_list"),
        )
    }
    if (creating) {
        CreateListDialog(onDismiss = { creating = false }, onCreate = { name -> creating = false; onCreateList(name) })
    }
}

/** Initial of the display name when signed in, else a person icon. */
@Composable
private fun AvatarButton(displayName: String?, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(4.dp)
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Settings" }
            .testTag("settings"),
        contentAlignment = Alignment.Center,
    ) {
        val initial = displayName?.trim()?.firstOrNull()?.uppercase()
        if (initial != null) {
            Text(initial, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
        } else {
            Icon(AppIcons.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
private fun ListRow(list: ListSummary, accountUserId: Long?, onClick: () -> Unit) {
    val shared = list.ownerId != null && list.ownerId != accountUserId
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .defaultMinSize(minHeight = 80.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("list_row_${list.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TonalIcon(if (shared) AppIcons.Group else AppIcons.ListIcon)
        Column(Modifier.weight(1f)) {
            Text(list.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${if (shared) "Shared by ${list.ownerName ?: ""}" else "Private list"} · ${list.completedCount} checked",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        CountBadge(list.activeCount)
    }
}

@Composable
private fun CreateListDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val valid = validListName(name) != null
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.exposeTestTags(),
        title = { Text("Create a new list") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("List name") },
                placeholder = { Text("Groceries") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onCreate(name) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("list_name"),
            )
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("cancel")) { Text("Cancel", fontWeight = FontWeight.Bold) } },
        confirmButton = {
            Button(onClick = { onCreate(name) }, enabled = valid, modifier = Modifier.testTag("create_list")) {
                Text("Create list", fontWeight = FontWeight.Bold)
            }
        },
    )
}
