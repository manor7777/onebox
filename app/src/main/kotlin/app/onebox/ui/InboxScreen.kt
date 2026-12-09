package app.onebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Account
import app.onebox.data.FolderRef
import app.onebox.data.MailItem
import app.onebox.data.PushStatus
import app.onebox.data.TextUtil
import app.onebox.mail.Mail
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch

/** The main screen: the unified inbox (every account's INBOX, newest first), or a folder picked in the drawer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    hz: HazeState, folder: FolderRef?,
    onMenu: () -> Unit, onOpen: (MailItem) -> Unit, onCompose: () -> Unit, onAddAccount: () -> Unit,
) {
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    val inbox by Mail.inbox.collectAsStateWithLifecycle()
    val lists by Mail.folderLists.collectAsStateWithLifecycle()
    val refreshing by Mail.refreshing.collectAsStateWithLifecycle()
    val loading by Mail.loadingFolder.collectAsStateWithLifecycle()
    val status by Mail.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val byId = accounts.associateBy { it.id }
    val items = if (folder == null) inbox else lists[folder.key].orEmpty()
    val busy = if (folder == null) refreshing else loading == folder.key
    val multi = accounts.size > 1

    LaunchedEffect(folder) { if (folder != null) Mail.loadFolder(folder) }

    Box(Modifier.fillMaxSize()) {
        GlassHeaderPage(
            hz,
            header = {
                PageHeaderRow(
                    title = folder?.let { f -> if (multi) "${f.label} · ${byId[f.accountId]?.tag.orEmpty()}" else f.label } ?: "Inbox",
                    modifier = Modifier.padding(horizontal = 12.dp),
                    leading = { GlassIconButton(hz, Icons.Outlined.Menu, "Folders", Modifier.padding(end = 12.dp), onClick = onMenu) },
                )
                // Say so when an account isn't receiving push right now.
                val trouble = accounts.mapNotNull { a -> (status[a.id] as? PushStatus.Error)?.let { a to it } }
                if (folder == null && trouble.isNotEmpty()) {
                    Text(
                        "Reconnecting ${trouble.joinToString { it.first.tag }}: ${trouble.first().second.message}",
                        Modifier.padding(horizontal = 20.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            },
        ) { headerH ->
            val ptr = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = busy,
                onRefresh = { scope.launch { if (folder == null) Mail.refreshAll() else Mail.loadFolder(folder) } },
                state = ptr,
                modifier = Modifier.fillMaxSize().haze(hz),
                indicator = {
                    PullToRefreshDefaults.Indicator(state = ptr, isRefreshing = busy, modifier = Modifier.align(Alignment.TopCenter).padding(top = headerH))
                },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 12.dp, end = 12.dp, top = headerH + 4.dp,
                        bottom = 112.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when {
                        accounts.isEmpty() -> item { Welcome(hz, onAddAccount) }
                        items.isEmpty() -> item {
                            Text(
                                if (busy) "Loading…" else if (folder == null) "Your inbox is empty." else "Nothing in this folder.",
                                Modifier.fillMaxWidth().padding(top = 64.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        else -> items(items, key = { it.key }) { m ->
                            val acct = byId[m.accountId]
                            if (folder == null) SwipeToArchive(onArchive = { scope.launch { Mail.archive(m) } }) {
                                MailRow(m, acct, showAccount = multi) { onOpen(m) }
                            } else MailRow(m, acct, showAccount = false) { onOpen(m) }
                        }
                    }
                }
            }
        }
        if (accounts.isNotEmpty()) GlassPillButton(
            hz, Icons.Outlined.Edit, "Compose",
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 20.dp).heightIn(min = 56.dp),
            onClick = onCompose,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToArchive(onArchive: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v != SwipeToDismissBoxValue.Settled) { onArchive(); true } else false
    })
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val start = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 24.dp),
                contentAlignment = if (start) Alignment.CenterStart else Alignment.CenterEnd,
            ) { Icon(Icons.Outlined.Archive, "Archive", tint = MaterialTheme.colorScheme.onPrimaryContainer) }
        },
    ) { content() }
}

/** A sender's colour for the avatar, stable per address. */
fun avatarColor(addr: String): Color = Color.hsl(((addr.lowercase().hashCode() and 0x7fffffff) % 360).toFloat(), 0.45f, 0.52f)

@Composable
fun Avatar(name: String, addr: String, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(avatarColor(addr.ifBlank { name })), contentAlignment = Alignment.Center) {
        Text(TextUtil.initial(name), color = Color.White, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
    }
}

/** The account a message belongs to: a small pill in the account's colour. */
@Composable
fun AccountTag(a: Account, modifier: Modifier = Modifier) {
    val c = Color(a.color)
    Row(
        modifier.clip(CircleShape).background(c.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(c))
        Text(
            a.tag, Modifier.padding(start = 5.dp).widthIn(max = 96.dp), style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * One message, Gmail-style: avatar, sender, subject and snippet; bold while unread. In the unified inbox a stripe in
 * the account's colour runs down the left edge and the account's tag sits by the date, so you can tell accounts apart.
 */
@Composable
fun MailRow(m: MailItem, account: Account?, showAccount: Boolean, onClick: () -> Unit) {
    val unread = !m.seen
    val shape = RoundedCornerShape(22.dp)
    val bg = if (unread) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer
    Row(
        Modifier.fillMaxWidth().clip(shape).background(bg).tap(onClick).height(IntrinsicSize.Min),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(if (showAccount && account != null) Color(account.color) else Color.Transparent))
        Row(Modifier.weight(1f).padding(start = 10.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)) {
            Avatar(m.fromName, m.fromAddr)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        m.fromName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium, style = MaterialTheme.typography.titleSmall,
                    )
                    if (showAccount && account != null) AccountTag(account, Modifier.padding(start = 6.dp))
                    Text(
                        TextUtil.listDate(m.date), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                        color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        m.subject, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium,
                    )
                    if (m.flagged) Icon(Icons.Filled.Star, "Starred", Modifier.padding(start = 6.dp).size(16.dp), tint = Color(0xFFF4B400))
                }
                if (!m.snippet.isNullOrBlank()) Text(
                    m.snippet, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Welcome(hz: HazeState, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 72.dp, start = 16.dp, end = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("One inbox for all your mail", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(
            "Add Gmail, iCloud, Yahoo or any IMAP account. New mail arrives instantly, and every account lands in this one inbox.",
            Modifier.padding(top = 10.dp, bottom = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        GlassPillButton(hz, Icons.Outlined.PersonAdd, "Add an account", onClick = onAdd)
    }
}
