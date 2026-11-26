package com.lmerynda.shoppinglist.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.lmerynda.shoppinglist.sync.isPlausibleEmail
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(
    state: SettingsState,
    dark: Boolean,
    onDarkChange: (Boolean) -> Unit,
    onSignIn: () -> Unit,
    onShareEmailsChange: (List<String>) -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
) {
    var confirmSignOut by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(title = "Settings", navigation = { BackButton(onBack) })
        Column(
            Modifier
                .weight(1f)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            SettingsGroup("Account") {
                if (state.accountUserId == null) {
                    AccountRow(initial = null, title = "Not signed in", detail = null)
                    Button(onClick = onSignIn, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp).testTag("sign_in")) {
                        Text("Sign in to sync", fontWeight = FontWeight.Bold)
                    }
                } else {
                    val name = state.displayName ?: ""
                    AccountRow(initial = name.trim().firstOrNull()?.uppercase(), title = name, detail = state.email)
                    if (state.sessionLost) {
                        Text(
                            "You were signed out on the server. Your lists still work here; sign in again to sync them.",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp).testTag("session_lost"),
                        )
                        Button(onClick = onSignIn, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp).testTag("sign_in")) {
                            Text("Sign in again", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            SettingsGroup("Appearance") {
                Row(
                    Modifier.fillMaxWidth().defaultMinSize(minHeight = 80.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TonalIcon(AppIcons.Palette)
                    Column(Modifier.weight(1f)) {
                        Text("Dark theme", fontWeight = FontWeight.Bold)
                        Text(
                            "Use darker colors throughout the app", fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Switch(
                        checked = dark,
                        onCheckedChange = onDarkChange,
                        colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.semantics { contentDescription = "Dark theme" }.testTag("dark_theme"),
                    )
                }
            }
            if (state.accountUserId != null) {
                SettingsGroup("Default sharing") {
                    DefaultSharing(state.shareEmails, onShareEmailsChange)
                }
                OutlinedButton(
                    onClick = { if (state.unsyncedCount > 0) confirmSignOut = true else onSignOut() },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("sign_out"),
                ) {
                    Text("Sign out", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            modifier = Modifier.exposeTestTags(),
            title = { Text("Sign out?") },
            text = {
                Text(
                    if (state.unsyncedCount == 1) "1 change hasn't synced yet and will be lost."
                    else "${state.unsyncedCount} changes haven't synced yet and will be lost.",
                )
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }, modifier = Modifier.testTag("cancel")) { Text("Cancel", fontWeight = FontWeight.Bold) } },
            confirmButton = {
                Button(onClick = { confirmSignOut = false; onSignOut() }, modifier = Modifier.testTag("confirm_sign_out")) {
                    Text("Sign out", fontWeight = FontWeight.Bold)
                }
            },
        )
    }
}

@Composable
private fun SettingsGroup(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Overline(label, Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp))
        content()
    }
}

@Composable
private fun AccountRow(initial: String?, title: String, detail: String?) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 88.dp).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (initial != null) {
                Text(initial, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            } else {
                Icon(AppIcons.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.testTag("account_name"))
            if (detail != null) {
                Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DefaultSharing(emails: List<String>, onChange: (List<String>) -> Unit) {
    var draft by remember { mutableStateOf("") }
    Text(
        "People added here automatically receive access to new lists.",
        fontSize = 14.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val add = {
            if (isPlausibleEmail(draft)) {
                onChange(emails + draft.trim())
                draft = ""
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("Email address") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.weight(1f).testTag("share_email"),
        )
        Button(onClick = add, enabled = isPlausibleEmail(draft), modifier = Modifier.testTag("add_share_email")) {
            Text("Add", fontWeight = FontWeight.Bold)
        }
    }
    Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
        if (emails.isEmpty()) {
            Text(
                "New lists are private by default.",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        for (email in emails) {
            Row(
                Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TonalIcon(AppIcons.Email)
                Text(email, modifier = Modifier.weight(1f).testTag("share_${email}"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { onChange(emails - email) }, modifier = Modifier.testTag("remove_${email}")) {
                    Icon(AppIcons.Close, contentDescription = "Remove ${email}")
                }
            }
        }
    }
}

@Composable
fun SignInScreen(
    state: SignInState,
    onRequestCode: (displayName: String, email: String) -> Unit,
    onVerify: (code: String) -> Unit,
    onChangeEmail: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    LaunchedEffect(state.signedIn) { if (state.signedIn) onDone() }
    var displayName by remember(state.displayName) { mutableStateOf(state.displayName) }
    var email by remember(state.email) { mutableStateOf(state.email) }
    // A code belongs to one request: going back to change the email and asking again starts with an empty field.
    var code by remember(state.step) { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(title = "Sign in", navigation = { BackButton(onBack) })
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Signing in keeps your lists in sync across devices and lets you share them. Everything keeps working on this phone without it.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (state.step) {
                SignInState.Step.REQUEST -> {
                    val ready = displayName.isNotBlank() && isPlausibleEmail(email) && !state.busy
                    OutlinedTextField(
                        value = displayName, onValueChange = { displayName = it }, label = { Text("Display name") },
                        placeholder = { Text("Alex") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("display_name"),
                    )
                    OutlinedTextField(
                        value = email, onValueChange = { email = it }, label = { Text("Email") },
                        placeholder = { Text("alex@example.com") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (ready) onRequestCode(displayName, email) }),
                        modifier = Modifier.fillMaxWidth().testTag("email"),
                    )
                    Button(
                        onClick = { onRequestCode(displayName, email) }, enabled = ready,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("send_code"),
                    ) {
                        Text(if (state.busy) "Please wait…" else "Send magic code", fontWeight = FontWeight.Bold)
                    }
                }
                SignInState.Step.VERIFY -> {
                    TextButton(onClick = onChangeEmail, modifier = Modifier.testTag("change_email")) { Text("Change email", fontWeight = FontWeight.Bold) }
                    Text("Enter the code sent to ${state.email}.")
                    OutlinedTextField(
                        value = code, onValueChange = { code = it }, label = { Text("Verification code") },
                        placeholder = { Text("ABC123") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { if (code.isNotBlank()) onVerify(code) }),
                        modifier = Modifier.fillMaxWidth().testTag("code"),
                    )
                    if (state.devCode != null) {
                        Text("Development code: ${state.devCode}", fontWeight = FontWeight.Bold, modifier = Modifier.testTag("dev_code"))
                    }
                    Button(
                        onClick = { onVerify(code) }, enabled = code.isNotBlank() && !state.busy,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("verify"),
                    ) {
                        Text(if (state.busy) "Signing in…" else "Sign in", fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (state.error != null) {
                Text(state.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sign_in_error"))
            }
        }
    }
}
