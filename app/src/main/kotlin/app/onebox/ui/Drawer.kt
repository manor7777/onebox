package app.onebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Account
import app.onebox.data.FolderKind
import app.onebox.data.FolderRef
import app.onebox.data.PushStatus
import app.onebox.mail.Mail

fun FolderKind.icon(): ImageVector = when (this) {
    FolderKind.Inbox -> Icons.Outlined.Inbox
    FolderKind.Starred -> Icons.Outlined.StarOutline
    FolderKind.Sent -> Icons.AutoMirrored.Outlined.Send
    FolderKind.Drafts -> Icons.Outlined.Drafts
    FolderKind.Archive -> Icons.Outlined.Archive
    FolderKind.All -> Icons.Outlined.MarkunreadMailbox
    FolderKind.Spam -> Icons.Outlined.Report
    FolderKind.Trash -> Icons.Outlined.Delete
    FolderKind.Other -> Icons.AutoMirrored.Outlined.Label
}

/**
 * The hamburger menu, a flat panel docked at the side: the unified Inbox, Archive and Spam on top, then each account,
 * collapsed to one line until tapped (remembered), opening to its own Inbox and folders.
 */
@Composable
fun FolderDrawer(
    accounts: List<Account>, selected: FolderRef?,
    onSelect: (FolderRef?) -> Unit, onAddAccount: () -> Unit, onSettings: () -> Unit, onDrafts: () -> Unit = {},
) {
    val folders by Mail.folders.collectAsStateWithLifecycle()
    val inbox by Mail.inbox.collectAsStateWithLifecycle()
    val status by Mail.status.collectAsStateWithLifecycle()
    val lists by Mail.folderLists.collectAsStateWithLifecycle()
    val expanded by Mail.prefs.expanded.collectAsStateWithLifecycle()
    val drafts by Mail.drafts.all.collectAsStateWithLifecycle()
    val unread = inbox.count { !it.seen }
    val line = MaterialTheme.colorScheme.outlineVariant
    Column(
        Modifier.fillMaxHeight().widthIn(max = 320.dp).fillMaxWidth(0.84f)
            .background(Color(LocalPalette.current.bar))
            .drawBehind { val w = 1.dp.toPx(); drawRect(line, androidx.compose.ui.geometry.Offset(size.width - w, 0f), androidx.compose.ui.geometry.Size(w, size.height)) }
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(vertical = 12.dp),
    ) {
        Text(
            "ONEBOX", Modifier.padding(start = Gutter, end = Gutter, top = 10.dp, bottom = 20.dp),
            style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 6.sp),
        )
        DrawerItem(Icons.Outlined.Inbox, "Inbox", selected == null, badge = unread.takeIf { it > 0 }?.toString()) { onSelect(null) }
        // Mail you started and didn't send. Only there when there is some.
        if (drafts.isNotEmpty()) DrawerItem(FolderKind.Drafts.icon(), "Drafts", false, badge = drafts.size.toString(), quietBadge = true, onClick = onDrafts)
        if (accounts.isNotEmpty()) DrawerItem(FolderKind.Archive.icon(), FolderRef.unifiedArchive.label, selected?.unifiedKind == FolderKind.Archive) { onSelect(FolderRef.unifiedArchive) }
        // One Spam (also what a server calls Junk) for every account, right under the inbox. Kept in sync quietly in the background (no alerts).
        if (accounts.isNotEmpty()) {
            val spamUnread = (lists[FolderRef.unifiedSpam.key].orEmpty()).count { !it.seen }
            DrawerItem(FolderKind.Spam.icon(), FolderRef.unifiedSpam.label, selected?.unifiedKind == FolderKind.Spam, badge = spamUnread.takeIf { it > 0 }?.toString(), quietBadge = true) {
                onSelect(FolderRef.unifiedSpam)
            }
        }
        if (accounts.isNotEmpty()) Eyebrow("Accounts", Modifier.padding(start = Gutter, end = Gutter, top = 26.dp, bottom = 8.dp))
        for (a in accounts) {
            val open = a.id in expanded
            val acctUnread = inbox.count { it.accountId == a.id && !it.seen }
            val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 90f else 0f, label = "chevron")
            // Tap the account to show or hide its folders; the choice is remembered.
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { Mail.prefs.toggleExpanded(a.id) }.padding(horizontal = Gutter, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(10.dp).clip(CircleShape).background(Color(a.color))) }
                Column(Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(a.tag, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (a.tag != a.email) Text(
                        a.email, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!open && acctUnread > 0) Text(acctUnread.toString(), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                StatusDot(status[a.id])
                Icon(
                    Icons.Outlined.ChevronRight, if (open) "Hide folders" else "Show folders",
                    Modifier.padding(start = 8.dp).size(20.dp).graphicsLayer { rotationZ = turn }, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.animation.AnimatedVisibility(open) {
                Column {
                    // This account's own inbox first, then everything else (its spam folder included).
                    val list = folders[a.id].orEmpty()
                    val inboxRef = FolderRef(a.id, list.firstOrNull { it.kind == FolderKind.Inbox }?.fullName ?: "INBOX", "Inbox")
                    DrawerItem(Icons.Outlined.Inbox, "Inbox", selected?.key == inboxRef.key, indent = 16.dp, badge = acctUnread.takeIf { it > 0 }?.toString()) { onSelect(inboxRef) }
                    val rest = list.filter { it.kind != FolderKind.Inbox }
                    if (rest.isEmpty()) Text("Folders appear after the first sync", Modifier.padding(horizontal = Gutter, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (f in rest) {
                        val ref = FolderRef(a.id, f.fullName, f.label)
                        DrawerItem(f.kind.icon(), f.label, selected?.key == ref.key, indent = 16.dp) { onSelect(ref) }
                    }
                }
            }
        }
        Hairline(Modifier.padding(vertical = 14.dp))
        DrawerItem(Icons.Outlined.PersonAdd, "Add account", false, onClick = onAddAccount)
        DrawerItem(Icons.Outlined.Settings, "Settings", false, onClick = onSettings)
    }
}

/** The push connection's state: green, amber or red. */
@Composable
fun StatusDot(s: PushStatus?) {
    val dark = LocalPalette.current.dark
    val (c, says) = when (s) {
        PushStatus.Live -> Color(if (dark) 0xFF4CB782 else 0xFF1F7A4D) to "Connected"
        PushStatus.Polling, PushStatus.Connecting -> Color(if (dark) 0xFFE0A84A else 0xFF9A6200) to (if (s == PushStatus.Polling) "Checked every 2 minutes" else "Connecting")
        is PushStatus.Error -> Color(if (dark) 0xFFE5776B else 0xFFB3372C) to "Can't connect"
        else -> MaterialTheme.colorScheme.outline to "Not connected"
    }
    Box(Modifier.size(7.dp).clip(CircleShape).background(c).semantics { contentDescription = says })
}

/** A row of the menu. The chosen one is raised, with an accent line down its edge. */
@Composable
private fun DrawerItem(icon: ImageVector, label: String, selected: Boolean, indent: androidx.compose.ui.unit.Dp = 0.dp, badge: String? = null, quietBadge: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (selected) c.surfaceContainerHighest else Color.Transparent)
            .drawBehind { if (selected) drawRect(c.primary, size = androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height)) }
            .selectable(selected, onClick = onClick).padding(start = Gutter + indent, end = Gutter),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (selected) c.primary else c.onSurfaceVariant)
        Text(label, Modifier.padding(start = 16.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (badge != null) Text(badge, style = MaterialTheme.typography.labelLarge, color = if (quietBadge) c.onSurfaceVariant else c.primary)
    }
}
