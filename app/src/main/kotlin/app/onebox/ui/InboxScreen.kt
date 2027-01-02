package app.onebox.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.draggable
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

/** The main screen: the unified inbox (every account's INBOX, newest first), or a folder picked in the drawer. */
@Composable
fun InboxScreen(
    folder: FolderRef?,
    onMenu: () -> Unit, onOpen: (MailItem) -> Unit, onCompose: () -> Unit, onAddAccount: () -> Unit, onSearch: () -> Unit = {},
) {
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    val inbox by Mail.inbox.collectAsStateWithLifecycle()
    val lists by Mail.folderLists.collectAsStateWithLifecycle()
    val refreshing by Mail.refreshing.collectAsStateWithLifecycle()
    val loading by Mail.loadingFolder.collectAsStateWithLifecycle()
    val status by Mail.status.collectAsStateWithLifecycle()
    val byId = accounts.associateBy { it.id }
    val all = if (folder == null) inbox else lists[folder.key].orEmpty()
    // The unread filter (the button at the bottom left), like iOS Mail's. Mail you open while filtering stays in the list
    // until you turn the filter off or switch folders, so you can go back to it; mail read any other way (a swipe, a
    // notification, another device) leaves at once.
    var unreadOnly by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val keep = remember(unreadOnly, folder?.key) { HashSet<String>() }
    val items = if (!unreadOnly) all else all.filter { !it.seen || it.key in keep }
    fun open(m: MailItem) { if (unreadOnly) keep.add(m.key); onOpen(m) }
    /** Swiped to read or unread. Where that takes it out of the list, it can be undone. */
    fun toggleRead(m: MailItem) {
        keep.remove(m.key)
        Mail.setSeen(m, !m.seen)
        if (unreadOnly && !m.seen) Mail.undo.value = Mail.UndoOffer("Marked as read") { Mail.setSeen(m, false) }
    }
    val unreadCount = all.count { !it.seen }
    val busy = if (folder == null) refreshing else loading == folder.key
    val multi = accounts.size > 1
    val folders by Mail.folders.collectAsStateWithLifecycle()
    val kind = folder?.let { it.unifiedKind ?: folders[it.accountId]?.firstOrNull { f -> f.fullName == it.fullName }?.kind }
    val swipeLeft by Mail.prefs.swipeLeft.collectAsStateWithLifecycle()
    val swipeRight by Mail.prefs.swipeRight.collectAsStateWithLifecycle()
    val densityId by Mail.prefs.density.collectAsStateWithLifecycle()
    val density = RowDensity.of(densityId)
    val listStyle by Mail.prefs.listStyle.collectAsStateWithLifecycle()
    val grouped = listStyle != "cards"

    LaunchedEffect(folder) { if (folder != null) Mail.loadFolder(folder) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PullPage(onRefresh = { Mail.pull(folder) }, modifier = Modifier.weight(1f)) { pulled ->
            Column(Modifier.fillMaxSize()) {
                PageHeader(folder?.label ?: "Inbox", leading = { SquareButton(Icons.Outlined.Menu, "Folders", onClick = onMenu) }) {
                    if (accounts.isNotEmpty()) SquareButton(Icons.Outlined.Search, "Search", onClick = onSearch)
                }
                // Whose folder this is.
                if (folder != null && multi && !folder.isUnified) byId[folder.accountId]?.let { a ->
                    AccountTag(a, Modifier.padding(start = Gutter, end = Gutter, bottom = 8.dp))
                }
                // Say so when an account isn't receiving push right now.
                val trouble = accounts.mapNotNull { a -> (status[a.id] as? PushStatus.Error)?.let { a to it } }
                if (folder == null && trouble.isNotEmpty()) Text(
                    "Reconnecting ${trouble.joinToString { it.first.tag }}: ${trouble.first().second.message}",
                    Modifier.padding(start = Gutter, end = Gutter, bottom = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                // The line always has its place, so the list doesn't shift when it shows. A pulled refresh has its own, above.
                Box(Modifier.fillMaxWidth().height(2.dp)) { if (busy && !pulled) LoadingLine() }
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = if (grouped) 0.dp else Gutter, end = if (grouped) 0.dp else Gutter, top = 6.dp,
                        // With no account there is no docked bar to keep the list off the gesture area.
                        bottom = 20.dp + if (accounts.isEmpty()) WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (grouped) 0.dp else density.gap),
                ) {
                    when {
                        accounts.isEmpty() -> item { Welcome(onAddAccount) }
                        items.isEmpty() -> item {
                            Text(
                                when {
                                    busy -> "Loading…"
                                    unreadOnly -> "No unread mail."
                                    kind == app.onebox.data.FolderKind.Spam -> "No spam. Hurray!"
                                    kind == app.onebox.data.FolderKind.Archive -> "Nothing archived yet."
                                    folder == null -> "Your inbox is empty."
                                    else -> "Nothing in this folder."
                                },
                                Modifier.padding(horizontal = if (grouped) Gutter else 0.dp, vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        grouped -> {
                            // A heading per day, then that day's mail as flat rows with hairlines between.
                            val inInbox = folder == null || folder.fullName.equals("INBOX", true)
                            val showAccount = multi && (folder == null || folder.isUnified)
                            val sections = items.groupBy { TextUtil.dayLabel(it.date) }
                            sections.entries.forEachIndexed { si, (label, list) ->
                                item(key = "day:$label") { DayHeading(label, first = si == 0) }
                                list.forEachIndexed { i, m ->
                                    item(key = m.key) {
                                        SwipeActions(m, inInbox, swipeLeft, swipeRight, androidx.compose.ui.graphics.RectangleShape, ::toggleRead) {
                                            ListRow(m, byId[m.accountId], showAccount, density, divider = i > 0) { open(m) }
                                        }
                                    }
                                }
                            }
                        }
                        else -> items(items, key = { it.key }) { m ->
                            SwipeActions(m, inInbox = folder == null || folder.fullName.equals("INBOX", true), left = swipeLeft, right = swipeRight, shape = MaterialTheme.shapes.medium, onToggleRead = ::toggleRead) {
                                MailRow(m, byId[m.accountId], showAccount = multi && (folder == null || folder.isUnified), d = density) { open(m) }
                            }
                        }
                    }
                }
            }
        }
        if (accounts.isNotEmpty()) DockedBar {
            UnreadFilterButton(active = unreadOnly, count = unreadCount) { unreadOnly = !unreadOnly }
            Spacer(Modifier.weight(1f))
            SolidButton("Compose", icon = Icons.Outlined.Edit, onClick = onCompose)
        }
    }
}

/**
 * The unread filter, after iOS Mail's filter button: off, a square button with the filter icon; on, it takes the accent
 * and says what is filtered ("Unread · 4"). Tap to toggle.
 */
@Composable
private fun UnreadFilterButton(active: Boolean, count: Int, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val tint = if (active) c.primary else c.onSurface
    val view = androidx.compose.ui.platform.LocalView.current
    Row(
        Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).clip(shape).background(c.surfaceContainerHigh).border(1.dp, if (active) c.primary else c.outline, shape)
            .toggleable(active, role = androidx.compose.ui.semantics.Role.Switch) { view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); onClick() }
            .semantics { stateDescription = if (active) "Showing unread only" else "Showing all mail" }
            .animateContentSize()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.FilterList, if (active) null else "Show unread only", Modifier.size(20.dp), tint = tint)
        if (active) Text(if (count > 0) "Unread · $count" else "Unread", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = tint)
    }
}

/**
 * Swipe actions (chosen in Settings), Gmail-style and deliberately hard to trigger by accident: the row must be dragged
 * past [SWIPE_TRIGGER] of its width; a quick flick does nothing. Crossing the line gives a haptic tick and the icon
 * grows, so you know letting go will act; drag back to cancel. Archive only applies in the inbox.
 */
@Composable
private fun SwipeActions(
    m: MailItem, inInbox: Boolean, left: String, right: String,
    shape: androidx.compose.ui.graphics.Shape, onToggleRead: (MailItem) -> Unit, content: @Composable () -> Unit,
) {
    val view = androidx.compose.ui.platform.LocalView.current
    fun effective(a: String) = if (a == "archive" && !inInbox) "none" else a
    val l = effective(left); val r = effective(right)
    val item by rememberUpdatedState(m)
    val curL by rememberUpdatedState(l)
    val curR by rememberUpdatedState(r)
    var width by remember { mutableIntStateOf(1) }
    var drag by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    val trigger = width * SWIPE_TRIGGER
    val dragState = androidx.compose.foundation.gestures.rememberDraggableState { d ->
        val next = drag + d
        // Only directions that have an action move; the other way barely budges.
        drag = when {
            next > 0 && curR == "none" -> 0f
            next < 0 && curL == "none" -> 0f
            else -> next.coerceIn(-width.toFloat(), width.toFloat())
        }
        val now = kotlin.math.abs(drag) >= trigger
        if (now != armed) {
            armed = now
            view.performHapticFeedback(if (now) android.view.HapticFeedbackConstants.CONTEXT_CLICK else android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    val goingRight = drag > 0
    val action = if (goingRight) r else l
    Box(Modifier.fillMaxWidth().onSizeChanged { width = it.width.coerceAtLeast(1) }) {
        if (drag != 0f && action != "none") {
            val (icon, label) = when (action) {
                "archive" -> Icons.Outlined.Archive to "Archive"
                "delete" -> Icons.Outlined.Delete to "Delete"
                else -> (if (m.seen) Icons.Outlined.MarkEmailUnread else Icons.Outlined.MarkEmailRead) to (if (m.seen) "Mark unread" else "Mark read")
            }
            val cs = MaterialTheme.colorScheme
            val bg = when {
                !armed -> cs.surfaceContainerHighest
                action == "delete" -> cs.errorContainer
                else -> cs.primary
            }
            val fg = when {
                !armed -> cs.onSurfaceVariant
                action == "delete" -> cs.onErrorContainer
                else -> cs.onPrimary
            }
            val scale by androidx.compose.animation.core.animateFloatAsState(if (armed) 1.2f else 0.9f, label = "swipeIcon")
            Row(
                Modifier.matchParentSize().clip(shape).background(bg).padding(horizontal = 24.dp),
                horizontalArrangement = if (goingRight) Arrangement.Start else Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, Modifier.graphicsLayer { scaleX = scale; scaleY = scale }, tint = fg)
                Text(label, Modifier.padding(start = 10.dp), color = fg, style = MaterialTheme.typography.labelLarge)
            }
        }
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(drag.roundToInt(), 0) }
                .draggable(
                    state = dragState,
                    orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                    onDragStopped = { _ ->
                        // Velocity is ignored on purpose: only the distance decides.
                        val act = when {
                            drag >= trigger -> curR
                            drag <= -trigger -> curL
                            else -> "none"
                        }
                        val sign = if (drag > 0) 1f else -1f
                        armed = false
                        when (act) {
                            "archive", "delete" -> {
                                androidx.compose.animation.core.animate(drag, sign * width, animationSpec = androidx.compose.animation.core.tween(160)) { v, _ -> drag = v }
                                if (act == "archive") Mail.archive(item) else Mail.delete(item)
                                drag = 0f
                            }
                            else -> {
                                if (act == "read") onToggleRead(item)
                                androidx.compose.animation.core.animate(drag, 0f, animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.7f)) { v, _ -> drag = v }
                            }
                        }
                    },
                ),
        ) { content() }
    }
}

/** How far (share of the row's width) a swipe must go before letting go acts. */
private const val SWIPE_TRIGGER = 0.4f

/** The sender's initial on a flat tile. */
@Composable
fun Avatar(name: String, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(Modifier.size(size).panel(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        Text(TextUtil.initial(name), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleMedium)
    }
}

/** The account a message belongs to: a small flat label with a dot in the account's colour. */
@Composable
fun AccountTag(a: Account, modifier: Modifier = Modifier) {
    Row(
        modifier.panel(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(Color(a.color)))
        Text(a.tag, Modifier.padding(start = 6.dp).widthIn(max = 96.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The login code in [m] while it can still be of use: for a day. */
@Composable
private fun freshCode(m: MailItem): String? {
    if (System.currentTimeMillis() - m.date > 24 * 3600_000L) return null
    return produceState(Mail.knownCode(m), m.key, m.snippet) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Mail.codeIn(m) } }.value
}

/** Copies a login code without opening anything. */
@Composable
internal fun CopyCode(code: String, modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LineButton("Copy code: $code", modifier, icon = Icons.Outlined.ContentCopy) { app.onebox.push.NotificationActions.copyCode(ctx, code) }
}

/** A day's heading above its mail. */
@Composable
fun DayHeading(label: String, first: Boolean) = Eyebrow(label, Modifier.padding(start = Gutter, end = Gutter, top = if (first) 8.dp else 26.dp, bottom = 8.dp))

@Composable
private fun UnreadDot(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) =
    Box(modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary).semantics { contentDescription = "Unread" })

@Composable
private fun Starred() = Icon(Icons.Filled.Star, "Starred", Modifier.padding(start = 6.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)

/**
 * A message in the grouped list (the default): a flat row, edge to edge, with a hairline above it. Unread mail gets an accent
 * dot in the left margin, a bolder sender and an accent time; read mail is plain. With several accounts, the account shows
 * as a small coloured dot and its name next to the time, nothing louder.
 */
@Composable
fun ListRow(m: MailItem, account: Account?, showAccount: Boolean, d: RowDensity, divider: Boolean, onClick: () -> Unit) {
    val unread = !m.seen
    val cs = MaterialTheme.colorScheme
    val main = cs.onSurface
    val sub = cs.onSurfaceVariant
    val hair = cs.outlineVariant
    // Hairlines start where the text does.
    val textStart = Gutter + (d.avatar?.let { it + 14.dp } ?: 0.dp)
    val tagged = showAccount && account != null
    Row(
        Modifier.fillMaxWidth().background(cs.background)
            .drawBehind { if (divider) drawRect(hair, androidx.compose.ui.geometry.Offset(textStart.toPx(), 0f), androidx.compose.ui.geometry.Size(size.width - textStart.toPx(), 1.dp.toPx())) }
            .clickable(onClick = onClick).padding(end = Gutter, top = d.pad, bottom = d.pad),
        verticalAlignment = if (d.oneLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        Box(Modifier.width(Gutter).then(if (d.oneLine) Modifier else Modifier.padding(top = 7.dp)), contentAlignment = Alignment.Center) {
            if (unread) UnreadDot(7.dp)
        }
        d.avatar?.let { Box(Modifier.padding(end = 14.dp)) { Avatar(m.fromName, it) } }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.fromName, if (d.oneLine) Modifier.widthIn(max = 130.dp) else Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    style = if (d == RowDensity.Compact || d.oneLine) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                )
                if (d.oneLine) Text(
                    m.subject, Modifier.padding(start = 10.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = sub,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (m.flagged) Starred()
                if (tagged) {
                    Box(Modifier.padding(start = 8.dp).size(7.dp).clip(CircleShape).background(Color(account!!.color)))
                    if (!d.oneLine) Text(
                        account.tag, Modifier.padding(start = 5.dp).widthIn(max = 90.dp), style = MaterialTheme.typography.labelMedium,
                        color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    TextUtil.listDate(m.date), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium,
                    color = if (unread) cs.primary else sub,
                )
            }
            if (!d.oneLine) {
                Text(
                    m.subject, maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                    fontWeight = if (unread) FontWeight.Medium else FontWeight.Normal,
                    style = if (d == RowDensity.Compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                )
                val code = freshCode(m)
            if (code != null) CopyCode(code, Modifier.padding(top = 6.dp))
            else if (d.snippetLines > 0 && !m.snippet.isNullOrBlank()) Small(m.snippet, maxLines = d.snippetLines)
            }
        }
    }
}

/** Row sizes for the message list (Settings → Message list). */
enum class RowDensity(
    val id: String, val label: String,
    val avatar: androidx.compose.ui.unit.Dp?, val pad: androidx.compose.ui.unit.Dp,
    val gap: androidx.compose.ui.unit.Dp, val snippetLines: Int, val oneLine: Boolean = false,
) {
    Comfortable("comfortable", "Comfortable", 46.dp, 16.dp, 12.dp, 2),
    Default("default", "Default", 40.dp, 12.dp, 10.dp, 1),
    Compact("compact", "Compact", 30.dp, 8.dp, 6.dp, 0),
    Minimal("minimal", "Minimal", null, 12.dp, 4.dp, 0, oneLine = true);

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: Default }
}

/**
 * One message on a flat card. Unread: a lighter card, bolder sender and subject, an accent dot and date. Read: only the
 * hairline, on the page's own colour. In the unified inbox a bar in the account's colour runs down the card's left edge and
 * the account's tag sits by the date, so you can tell accounts apart.
 */
@Composable
fun MailRow(m: MailItem, account: Account?, showAccount: Boolean, d: RowDensity = RowDensity.Default, onClick: () -> Unit) {
    val unread = !m.seen
    val cs = MaterialTheme.colorScheme
    val sub = cs.onSurfaceVariant
    val tagged = showAccount && account != null
    Row(
        Modifier.fillMaxWidth().panel(if (unread) cs.surfaceContainerHigh else cs.background).clickable(onClick = onClick)
            .drawBehind { if (tagged) drawRect(Color(account!!.color), size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height)) }
            .padding(start = 14.dp, end = 14.dp, top = d.pad, bottom = d.pad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val date = @Composable {
            Text(TextUtil.listDate(m.date), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelMedium, color = if (unread) cs.primary else sub)
        }
        if (d.oneLine) {
            if (unread) UnreadDot(7.dp, Modifier.padding(end = 8.dp))
            Text(
                m.fromName, Modifier.widthIn(max = 120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium,
            )
            Text(m.subject, Modifier.padding(start = 10.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = sub, style = MaterialTheme.typography.bodyMedium)
            if (m.flagged) Starred()
            if (tagged) Box(Modifier.padding(start = 8.dp).size(8.dp).clip(CircleShape).background(Color(account!!.color)))
            date()
            return@Row
        }
        d.avatar?.let { Box(Modifier.padding(end = 14.dp)) { Avatar(m.fromName, it) } }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.fromName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    style = if (d == RowDensity.Compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                )
                if (tagged) AccountTag(account!!, Modifier.padding(start = 6.dp))
                date()
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.subject, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (unread) FontWeight.Medium else FontWeight.Normal,
                    style = if (d == RowDensity.Compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                )
                if (m.flagged) Starred()
                if (unread) UnreadDot(7.dp, Modifier.padding(start = 8.dp))
            }
            val code = freshCode(m)
            if (code != null) CopyCode(code, Modifier.padding(top = 6.dp))
            else if (d.snippetLines > 0 && !m.snippet.isNullOrBlank()) Small(m.snippet, maxLines = d.snippetLines)
        }
    }
}

@Composable
private fun Welcome(onAdd: () -> Unit) {
    Column(Modifier.padding(horizontal = Gutter, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("One inbox for all your mail", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Add Gmail, iCloud, Yahoo or any IMAP account. New mail arrives instantly, and every account lands in this one inbox.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
        )
        SolidButton("Add an account", icon = Icons.Outlined.PersonAdd, onClick = onAdd)
    }
}
