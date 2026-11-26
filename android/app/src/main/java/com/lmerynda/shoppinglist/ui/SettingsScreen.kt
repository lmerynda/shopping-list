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
import androidx.compose.material3.Button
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
fun SettingsScreen(state: SettingsState, dark: Boolean, onDarkChange: (Boolean) -> Unit, onSignIn: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(title = "Settings", navigation = { BackButton(onBack) })
        Column(
            Modifier
                .weight(1f)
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
        }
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

/** Placeholder until the sign-in flow is built. */
@Composable
fun SignInScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        AppTopBar(title = "Sign in", navigation = { BackButton(onBack) })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Sign in") }
    }
}
