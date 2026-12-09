package app.onebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Account
import app.onebox.data.FolderKind
import app.onebox.data.FolderRef
import app.onebox.data.PushStatus
import app.onebox.mail.Mail
import dev.chrisbanes.haze.HazeState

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
 * The hamburger menu, a frosted glass panel over the inbox: the one unified Inbox on top, then each account's other
 * folders (its own INBOX is already part of the unified one).
 */
@Composable
fun FolderDrawer(
    hz: HazeState, accounts: List<Account>, selected: FolderRef?,
    onSelect: (FolderRef?) -> Unit, onAddAccount: () -> Unit, onSettings: () -> Unit,
) {
    val folders by Mail.folders.collectAsStateWithLifecycle()
    val inbox by Mail.inbox.collectAsStateWithLifecycle()
    val status by Mail.status.collectAsStateWithLifecycle()
    val unread = inbox.count { !it.seen }
    Column(
        Modifier.fillMaxHeight().widthIn(max = 320.dp).fillMaxWidth(0.84f)
            .glass(hz, RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp), corner = 32.dp)
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Text("Onebox", Modifier.padding(start = 12.dp, top = 8.dp, bottom = 16.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        DrawerItem(Icons.Outlined.Inbox, "Inbox", selected == null, badge = unread.takeIf { it > 0 }?.toString()) { onSelect(null) }
        // One Spam & junk for every account, right under the inbox.
        if (accounts.isNotEmpty()) DrawerItem(FolderKind.Spam.icon(), FolderRef.unifiedSpam.label, selected?.isUnifiedSpam == true) { onSelect(FolderRef.unifiedSpam) }
        for (a in accounts) {
            Spacer(Modifier.height(18.dp))
            Row(Modifier.padding(start = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(a.color)))
                Text(
                    a.email, Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                StatusDot(status[a.id])
            }
            // Inbox and Spam are unified above.
            val list = folders[a.id].orEmpty().filter { it.kind != FolderKind.Inbox && it.kind != FolderKind.Spam }
            if (list.isEmpty()) Text("Folders appear after the first sync", Modifier.padding(start = 14.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (f in list) {
                val ref = FolderRef(a.id, f.fullName, f.label)
                DrawerItem(f.kind.icon(), f.label, selected?.key == ref.key) { onSelect(ref) }
            }
        }
        Spacer(Modifier.height(18.dp))
        DrawerItem(Icons.Outlined.PersonAdd, "Add account", false, onClick = onAddAccount)
        DrawerItem(Icons.Outlined.Settings, "Settings", false, onClick = onSettings)
    }
}

@Composable
fun StatusDot(s: PushStatus?) {
    val c = when (s) {
        PushStatus.Live -> Color(0xFF34C759)
        PushStatus.Polling, PushStatus.Connecting -> Color(0xFFFFB020)
        is PushStatus.Error -> Color(0xFFFF453A)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    }
    Box(Modifier.size(7.dp).clip(CircleShape).background(c))
}

@Composable
private fun DrawerItem(icon: ImageVector, label: String, selected: Boolean, badge: String? = null, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f) else Color.Transparent
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(bg).tap(onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            label, Modifier.padding(start = 16.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
        if (badge != null) Text(badge, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}
