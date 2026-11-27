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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Exposes test tags as uiautomator resource ids. Needed on the root and on every dialog/popup (own composition). */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.exposeTestTags(): Modifier = semantics { testTagsAsResourceId = true }

/** "Shared with ana@example.com" ("Shared with ana" when [short], for one-line rows), "Shared with 2 people"; null when nobody. */
fun sharedWithLabel(emails: List<String>, short: Boolean = false): String? = when (emails.size) {
    0 -> null
    1 -> "Shared with ${if (short) emails[0].substringBefore('@') else emails[0]}"
    else -> "Shared with ${emails.size} people"
}

/** "1 item", "3 items". */
fun plural(count: Int, one: String, many: String): String = "$count ${if (count == 1) one else many}"

/**
 * Top app bar: an optional 48dp navigation slot, title with an optional subtitle, actions. Without navigation the title
 * starts at the 20dp content gutter, in line with what's below it.
 */
@Composable
fun AppTopBar(
    title: String,
    subtitle: String? = null,
    /** The app's own title on Home, one step above every other heading. */
    large: Boolean = false,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.statusBars)
            .defaultMinSize(minHeight = 72.dp)
            .padding(start = if (navigation == null) 20.dp else 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (navigation != null) {
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { navigation() }
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }.testTag("title"),
            )
            if (subtitle != null) {
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("subtitle"),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack, modifier = Modifier.testTag("back")) {
        Icon(AppIcons.ArrowBack, contentDescription = "Back")
    }
}

/** Rounded tonal square holding an icon (`.list-leading`, `.category-icon`, `.setting-icon`). */
@Composable
fun TonalIcon(icon: ImageVector, size: Int = 40, iconSize: Int = 24, contentDescription: String? = null, neutral: Boolean = false) {
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (neutral) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription, Modifier.size(iconSize.dp),
            tint = if (neutral) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

/** Small uppercase group label; a heading for screen readers. */
@Composable
fun Overline(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), modifier.semantics { heading() }, color = MaterialTheme.colorScheme.primary,
        fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
    )
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(
            Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("empty_title"))
        Spacer(Modifier.height(4.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** What the sync state means for the person: nothing to say, changes waiting, or sync stopped until they sign in. */
data class SyncStatus(val signedIn: Boolean, val unsynced: Int, val sessionLost: Boolean, val reachable: Boolean)

/**
 * One line under the top bar when sync needs attention. Waiting changes show only after a few seconds, so a normal
 * online edit (synced within a second) never flickers it. A lost session shows at once and is tappable.
 */
@Composable
fun SyncStatusLine(status: SyncStatus, onSignIn: () -> Unit) {
    var waitingLong by remember { mutableStateOf(false) }
    LaunchedEffect(status.unsynced > 0) {
        waitingLong = false
        if (status.unsynced > 0) {
            delay(3_000)
            waitingLong = true
        }
    }
    // Out of reach for a while with nothing to send: a partner's changes may be missing, so say what is shown.
    var offlineLong by remember { mutableStateOf(false) }
    LaunchedEffect(status.reachable) {
        offlineLong = false
        if (!status.reachable) {
            delay(5_000)
            offlineLong = true
        }
    }
    val text = when {
        !status.signedIn -> null
        status.sessionLost -> "Sync paused"
        waitingLong && status.unsynced > 0 -> "Saved on this phone · ${plural(status.unsynced, "change", "changes")} waiting to sync"
        offlineLong -> "Offline · showing the saved list"
        else -> null
    } ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (status.sessionLost) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (status.sessionLost) {
                    Modifier
                        .clickable(onClickLabel = "Sign in again", role = Role.Button, onClick = onSignIn)
                        .semantics(mergeDescendants = true) {}
                } else {
                    Modifier
                },
            )
            .defaultMinSize(minHeight = if (status.sessionLost) 48.dp else 44.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("sync_status"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val color = if (status.sessionLost) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant
        Icon(AppIcons.CloudOff, null, Modifier.size(20.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color, modifier = Modifier.weight(1f))
        // Says it can be tapped.
        if (status.sessionLost) Text("Sign in again", style = MaterialTheme.typography.labelLarge, color = color)
    }
}
