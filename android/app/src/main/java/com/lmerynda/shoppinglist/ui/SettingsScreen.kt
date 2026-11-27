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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lmerynda.shoppinglist.sync.MAX_SHARE_EMAILS
import com.lmerynda.shoppinglist.sync.isPlausibleEmail
import com.lmerynda.shoppinglist.sync.normalizeShareEmails

@Composable
fun SettingsScreen(
    state: SettingsState,
    theme: String?,
    onThemeChange: (String?) -> Unit,
    onSignIn: () -> Unit,
    onShareEmailsChange: (List<String>) -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
) {
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(title = "Settings", navigation = { BackButton(onBack) })
        Column(
            Modifier
                .weight(1f)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsGroup("Account") {
                if (state.accountUserId == null) {
                    AccountRow(initial = null, title = "Not signed in", detail = "Lists are kept on this phone only")
                    Button(onClick = onSignIn, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp).fillMaxWidth().testTag("sign_in")) {
                        Text("Sign in to sync and share")
                    }
                } else {
                    val name = state.displayName ?: ""
                    AccountRow(initial = name.trim().firstOrNull()?.uppercase(), title = name, detail = state.email)
                    if (state.sessionLost) {
                        Text(
                            "Your sign-in expired. Your lists still work on this phone; sign in again to sync them.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier
                                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("session_lost"),
                        )
                        Button(onClick = onSignIn, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp).fillMaxWidth().testTag("sign_in")) {
                            Text("Sign in again")
                        }
                    }
                }
            }
            SettingsGroup("Theme") {
                // System, Light or Dark: following the system stays a choice after picking one.
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp).heightIn(min = 48.dp)) {
                    val options = listOf(null to "System", "light" to "Light", "dark" to "Dark")
                    options.forEachIndexed { index, (value, label) ->
                        SegmentedButton(
                            selected = theme == value,
                            onClick = { onThemeChange(value) },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            colors = SegmentedButtonDefaults.colors(inactiveContainerColor = Color.Transparent),
                            modifier = Modifier.testTag("theme_${label.lowercase()}"),
                        ) { Text(label) }
                    }
                }
            }
            if (state.accountUserId != null) {
                SettingsGroup("Default sharing") {
                    DefaultSharing(state.shareEmails, state.sharesRejected, state.sessionLost, onShareEmailsChange)
                }
                OutlinedButton(
                    onClick = { confirmSignOut = true },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("sign_out"),
                ) {
                    Text("Sign out")
                }
            }
        }
    }
    if (confirmSignOut) {
        val losing = state.unsyncedCount > 0
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            modifier = Modifier.exposeTestTags(),
            title = { Text("Sign out?") },
            text = {
                Text(
                    if (losing) {
                        "${plural(state.unsyncedCount, "change hasn't", "changes haven't")} synced yet and will be lost. " +
                            "Everything else stays in your account."
                    } else {
                        "Your lists stay in your account and leave this phone until you sign in again."
                    },
                    modifier = Modifier.testTag("sign_out_message"),
                )
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }, modifier = Modifier.testTag("cancel")) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = { confirmSignOut = false; onSignOut() },
                    colors = if (losing) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)
                    else ButtonDefaults.buttonColors(),
                    modifier = Modifier.testTag("confirm_sign_out"),
                ) {
                    Text(if (losing) "Sign out anyway" else "Sign out")
                }
            },
        )
    }
}

@Composable
private fun SettingsGroup(label: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Overline(label, Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 12.dp))
        content()
    }
}

@Composable
private fun AccountRow(initial: String?, title: String, detail: String?) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 72.dp).padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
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
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("account_name"))
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun DefaultSharing(emails: List<String>, rejected: Boolean, sessionLost: Boolean, onChange: (List<String>) -> Unit) {
    val full = emails.size >= MAX_SHARE_EMAILS
    // A format error shows only after trying to add or leaving the field, not while the address is being typed.
    var attempted by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val duplicate = normalizeShareEmails(listOf(draft)).firstOrNull() in emails
    val addable = isPlausibleEmail(draft) && !full && !duplicate
    val tappable = draft.isNotBlank() && !full && !duplicate
    val bringIntoView = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    // Keep the field, its messages and the first address above the keyboard: again whenever the keyboard's height
    // changes (it animates in) or a message appears, while the field has focus.
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    var blockSize by remember { mutableStateOf(IntSize.Zero) }
    val firstAddressPx = with(LocalDensity.current) { 64.dp.toPx() }
    LaunchedEffect(imeBottom, attempted, duplicate, focused, emails.size, blockSize) {
        // The field and its messages (the measured block) plus one address row below it, not the whole list,
        // which can be taller than the space above the keyboard.
        if (focused) bringIntoView.bringIntoView(Rect(0f, 0f, blockSize.width.toFloat(), blockSize.height + firstAddressPx))
    }
    Text(
        "Lists you create from now on are shared with these people. Lists you already have don't change.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
    Column(Modifier.bringIntoViewRequester(bringIntoView).onSizeChanged { blockSize = it }) {
    // Top-aligned: the field grows when it shows a message, and the button stays level with its box.
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val add = {
            if (addable) {
                onChange(normalizeShareEmails(emails + draft.trim()))
                draft = ""
                attempted = false
            } else if (draft.isNotBlank()) {
                attempted = true
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it; attempted = false },
            label = { Text("Email address") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { add() }),
            isError = attempted && !isPlausibleEmail(draft),
            supportingText = when {
                attempted && !isPlausibleEmail(draft) -> { { Text("Enter a full email address, like ana@example.com") } }
                duplicate -> { { Text("Already added") } }
                else -> null
            },
            modifier = Modifier
                .weight(1f)
                .onFocusChanged {
                    focused = it.isFocused
                    if (!it.isFocused && draft.isNotBlank()) attempted = true
                }
                .testTag("share_email"),
        )
        // The field's floating label sits above its box; the top padding centres the button on the box itself.
        Button(onClick = add, enabled = tappable, modifier = Modifier.padding(top = 8.dp).defaultMinSize(minHeight = 52.dp).testTag("add_share_email")) {
            Text("Add")
        }
    }
    if (sessionLost) {
        Text(
            "Changes here are saved when you sign in again.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp),
        )
    }
    if (full) {
        Text(
            "That's the most: $MAX_SHARE_EMAILS people.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp),
        )
    }
    if (rejected) {
        Text(
            "The server didn't accept this list of people, so it isn't saved yet. Check the addresses; your lists keep syncing.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("shares_rejected"),
        )
    }
    }
    Column(Modifier.padding(top = 8.dp, bottom = 12.dp)) {
        if (emails.isEmpty()) {
            Text(
                "No one yet: new lists stay private.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        for (email in emails) {
            Row(
                Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).padding(start = 20.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TonalIcon(AppIcons.Email)
                // Addresses wrap instead of losing their domain to an ellipsis.
                // A zero-width space before "@" lets a long address break there rather than inside the domain.
                Text(email.replace("@", "\u200B@"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag("share_${email}"))
                IconButton(onClick = { onChange(emails - email) }, modifier = Modifier.testTag("remove_${email}")) {
                    Icon(AppIcons.Close, contentDescription = "Stop sharing new lists with $email")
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
    onResendCode: () -> Unit,
    onCodeEdited: () -> Unit,
    onChangeEmail: () -> Unit,
    onBack: () -> Unit,
) {
    // Saveable: leaving for the mail app and coming back (or a rotation) keeps what was typed.
    var displayName by rememberSaveable(state.displayName) { mutableStateOf(state.displayName) }
    var email by rememberSaveable(state.email) { mutableStateOf(state.email) }
    // A code belongs to one request: a new request (resend, or change email and ask again) starts with an empty field.
    var code by rememberSaveable(state.step, state.codeRequest) { mutableStateOf("") }
    val busy = state.busy != null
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
            when (state.step) {
                SignInState.Step.REQUEST -> {
                    Text(
                        if (state.recoveringEmail != null) "Your sign-in expired. Sign in again to sync this phone's lists."
                        else "Signing in keeps your lists in sync across devices and lets you share them. Everything keeps working on this phone without it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val ready = displayName.isNotBlank() && isPlausibleEmail(email) && !busy
                    OutlinedTextField(
                        value = displayName, onValueChange = { displayName = it }, label = { Text("Your name") },
                        placeholder = { Text("Alex") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                        supportingText = { Text("Shown to people you share lists with") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().testTag("display_name"),
                    )
                    OutlinedTextField(
                        value = email, onValueChange = { email = it }, label = { Text("Email") },
                        placeholder = { Text("alex@example.com") }, singleLine = true, shape = RoundedCornerShape(12.dp),
                        // Locked to the expired account, and looking locked: readable text, no focus ring.
                        enabled = state.recoveringEmail == null,
                        colors = OutlinedTextFieldDefaults.colors(
                            disabledTextColor = MaterialTheme.colorScheme.onSurface,
                            disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            disabledSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            disabledBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                        supportingText = state.recoveringEmail?.let { { Text("To use another account, sign out in Settings first.") } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                        keyboardActions = KeyboardActions(onDone = { if (ready) onRequestCode(displayName, email) }),
                        modifier = Modifier.fillMaxWidth().testTag("email"),
                    )
                    Button(
                        onClick = { onRequestCode(displayName, email) }, enabled = ready,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("send_code"),
                    ) {
                        Text(if (state.busy == SignInState.Busy.SENDING) "Sending…" else "Email me a code")
                    }
                    if (state.error != null) {
                        Text(
                            state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("sign_in_error"),
                        )
                    }
                }
                SignInState.Step.VERIFY -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(state.codeRequest) { focus.requestFocus() }
                    // A code the server refused is cleared, so the next try is typed fresh (the error stays until then). After
                    // a network failure the code stays: Sign in tries it again without another trip to the email.
                    LaunchedEffect(state.codeRefused) { if (state.codeRefused > 0) code = "" }
                    Text("Check your email", style = MaterialTheme.typography.titleMedium)
                    Column {
                        Text("Enter the code sent to", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(state.email, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            if (state.recoveringEmail == null) {
                                TextButton(onClick = onChangeEmail, modifier = Modifier.testTag("change_email")) { Text("Change") }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = code,
                        // Codes are 6 letters and digits; typed lowercase is the same code. The 6th character signs in.
                        onValueChange = { typed ->
                            val next = typed.filter { it.isLetterOrDigit() }.uppercase().take(CODE_LENGTH)
                            // Only a change submits: a 7th key press leaves the code as it was and must not resend it.
                            val changed = next != code
                            code = next
                            if (changed) onCodeEdited()
                            if (changed && next.length == CODE_LENGTH && !busy) onVerify(next)
                        },
                        label = { Text("Code from the email") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        isError = state.error != null,
                        supportingText = state.error?.let { error ->
                            {
                                Text(error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("sign_in_error"))
                            }
                        },
                        textStyle = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp),
                        // Password type: a number row and no suggestion strip (codes mix digits and letters). Shown as typed.
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false, imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { if (code.length == CODE_LENGTH && !busy) onVerify(code) }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("code"),
                    )
                    if (state.devCode != null) {
                        Text(
                            "Development code: ${state.devCode}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                            modifier = Modifier.testTag("dev_code"),
                        )
                    }
                    Button(
                        onClick = { onVerify(code) }, enabled = code.length == CODE_LENGTH && !busy,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).testTag("verify"),
                    ) {
                        Text(if (state.busy == SignInState.Busy.VERIFYING) "Signing in…" else "Sign in")
                    }
                    TextButton(onClick = onResendCode, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("resend_code")) {
                        Text(if (state.busy == SignInState.Busy.SENDING) "Sending…" else "Send a new code")
                    }
                }
            }
        }
    }
}

private const val CODE_LENGTH = 6
