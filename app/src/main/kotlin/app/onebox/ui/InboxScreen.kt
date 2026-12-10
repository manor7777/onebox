package app.onebox.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.coerceAtMost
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
    val all = if (folder == null) inbox else lists[folder.key].orEmpty()
    // The unread filter (the button at the bottom left), like iOS Mail's. Mail you open while filtering stays in the list
    // until you turn the filter off or switch folders, so it doesn't vanish from under your finger.
    var unreadOnly by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val keep = remember(unreadOnly, folder?.key) { HashSet<String>() }
    val items = if (!unreadOnly) all else {
        all.forEach { if (!it.seen) keep.add(it.key) }
        all.filter { it.key in keep }
    }
    val unreadCount = all.count { !it.seen }
    val busy = if (folder == null) refreshing else loading == folder.key
    val multi = accounts.size > 1
    val swipeLeft by Mail.prefs.swipeLeft.collectAsStateWithLifecycle()
    val swipeRight by Mail.prefs.swipeRight.collectAsStateWithLifecycle()
    val densityId by Mail.prefs.density.collectAsStateWithLifecycle()
    val density = RowDensity.of(densityId)
    val listStyle by Mail.prefs.listStyle.collectAsStateWithLifecycle()
    val grouped = listStyle != "cards"

    LaunchedEffect(folder) { if (folder != null) Mail.loadFolder(folder) }

    Box(Modifier.fillMaxSize()) {
        GlassHeaderPage(
            hz,
            header = {
                PageHeaderRow(
                    title = folder?.let { f -> if (multi && !f.isUnifiedSpam) "${f.label} · ${byId[f.accountId]?.tag.orEmpty()}" else f.label } ?: "Inbox",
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
                modifier = Modifier.fillMaxSize().haze(hz).glassBackdrop(),
                indicator = {
                    PullToRefreshDefaults.Indicator(state = ptr, isRefreshing = busy, modifier = Modifier.align(Alignment.TopCenter).padding(top = headerH))
                },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = if (grouped) 14.dp else 12.dp, end = if (grouped) 14.dp else 12.dp, top = headerH + ScrimFade + 6.dp,
                        bottom = 112.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(if (grouped) 0.dp else density.gap),
                ) {
                    when {
                        accounts.isEmpty() -> item { Welcome(hz, onAddAccount) }
                        items.isEmpty() -> item {
                            Text(
                                when {
                                    busy -> "Loading…"
                                    unreadOnly -> "No unread mail."
                                    folder == null -> "Your inbox is empty."
                                    else -> "Nothing in this folder."
                                },
                                Modifier.fillMaxWidth().padding(top = 64.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                        grouped -> {
                            // Apple Mail-style: a heading per day, then that day's mail on one glass sheet.
                            val inInbox = folder == null || folder.fullName.equals("INBOX", true)
                            val showAccount = multi && (folder == null || folder.isUnifiedSpam)
                            val sections = items.groupBy { TextUtil.dayLabel(it.date) }
                            sections.entries.forEachIndexed { si, (label, list) ->
                                item(key = "day:$label") { DayHeading(label, first = si == 0) }
                                list.forEachIndexed { i, m ->
                                    item(key = m.key) {
                                        val shape = sheetShape(first = i == 0, last = i == list.lastIndex, density.corner)
                                        SwipeActions(m, inInbox, swipeLeft, swipeRight, shape = shape, extend = 0.dp) {
                                            ListRow(m, byId[m.accountId], showAccount, density, shape, divider = i > 0) { onOpen(m) }
                                        }
                                    }
                                }
                            }
                        }
                        else -> items(items, key = { it.key }) { m ->
                            val acct = byId[m.accountId]
                            val shape = RoundedCornerShape(density.corner)
                            SwipeActions(m, inInbox = folder == null || folder.fullName.equals("INBOX", true), left = swipeLeft, right = swipeRight, shape = shape, extend = density.corner) {
                                MailRow(m, acct, showAccount = multi && (folder == null || folder.isUnifiedSpam), d = density) { onOpen(m) }
                            }
                        }
                    }
                }
            }
        }
        if (accounts.isNotEmpty()) UnreadFilterButton(
            hz, active = unreadOnly, count = unreadCount,
            modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 20.dp, bottom = 20.dp),
            onClick = { unreadOnly = !unreadOnly },
        )
        if (accounts.isNotEmpty()) GlassPillButton(
            hz, Icons.Outlined.Edit, "Compose",
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 20.dp, bottom = 20.dp).heightIn(min = 56.dp),
            onClick = onCompose,
        )
    }
}

/**
 * The unread filter, after iOS Mail's filter button but in Onebox's glass: off, a round glass button with the filter
 * icon; on, it grows into a pill tinted in the accent colour that says what is filtered ("Unread · 4"). Tap to toggle.
 */
@Composable
private fun UnreadFilterButton(hz: HazeState, active: Boolean, count: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val tint by androidx.compose.animation.animateColorAsState(if (active) accent else MaterialTheme.colorScheme.onSurface, label = "filterTint")
    val fill by androidx.compose.animation.animateColorAsState(if (active) accent.copy(alpha = 0.20f) else Color.Transparent, label = "filterFill")
    val view = androidx.compose.ui.platform.LocalView.current
    Row(
        modifier.heightIn(min = 56.dp).widthIn(min = 56.dp).glass(hz).background(fill, CircleShape)
            .then(if (active) Modifier.accentRim(accent) else Modifier)
            .tap { view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); onClick() }
            .semantics { role = androidx.compose.ui.semantics.Role.Switch; stateDescription = if (active) "Showing unread only" else "Showing all mail" }
            .animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.FilterList, if (active) null else "Show unread only", Modifier.size(22.dp), tint = tint)
        if (active) Text(
            if (count > 0) "Unread · $count" else "Unread", Modifier.padding(start = 8.dp),
            fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge, color = tint,
        )
    }
}

private fun Modifier.accentRim(c: Color) = this.border(1.5.dp, c.copy(alpha = 0.7f), CircleShape)

/**
 * Swipe actions (chosen in Settings), Gmail-style and deliberately hard to trigger by accident: the row must be dragged
 * past [SWIPE_TRIGGER] of its width; a quick flick does nothing. Crossing the line gives a haptic tick and the icon
 * grows, so you know letting go will act; drag back to cancel. Archive only applies in the inbox.
 */
@Composable
private fun SwipeActions(
    m: MailItem, inInbox: Boolean, left: String, right: String,
    shape: androidx.compose.ui.graphics.Shape, extend: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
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
                else -> cs.primaryContainer
            }
            val fg = when {
                !armed -> cs.onSurfaceVariant
                action == "delete" -> cs.onErrorContainer
                else -> cs.onPrimaryContainer
            }
            val scale by androidx.compose.animation.core.animateFloatAsState(if (armed) 1.2f else 0.9f, label = "swipeIcon")
            Row(
                Modifier.matchParentSize()
                    // Only the strip the row has uncovered: the glass row is see-through, so colour under it would show.
                    .drawWithContent {
                        val w = kotlin.math.abs(drag) + extend.toPx()
                        val left = if (goingRight) 0f else size.width - w
                        clipRect(left = left, right = left + w) { this@drawWithContent.drawContent() }
                    }
                    .clip(shape).background(bg).padding(horizontal = 24.dp),
                horizontalArrangement = if (goingRight) Arrangement.Start else Arrangement.End, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, Modifier.graphicsLayer { scaleX = scale; scaleY = scale }, tint = fg)
                Text(label, Modifier.padding(start = 10.dp), color = fg, fontWeight = FontWeight.SemiBold)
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
                                scope.launch { if (act == "archive") Mail.archive(item) else Mail.delete(item); drag = 0f } // back in place if the server refused and the row stays
                            }
                            else -> {
                                if (act == "read") scope.launch { Mail.setSeen(item, !item.seen) }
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

/** A day's heading above its sheet, in the small, quiet style of iOS section headers. */
@Composable
fun DayHeading(label: String, first: Boolean) {
    Text(
        label, Modifier.padding(start = 6.dp, top = if (first) 2.dp else 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One row's piece of a day's sheet: only the first row has top corners and only the last has bottom ones. */
fun sheetShape(first: Boolean, last: Boolean, corner: androidx.compose.ui.unit.Dp) = RoundedCornerShape(
    topStart = if (first) corner else 0.dp, topEnd = if (first) corner else 0.dp,
    bottomStart = if (last) corner else 0.dp, bottomEnd = if (last) corner else 0.dp,
)

/**
 * A message in the grouped list (the default): no card of its own, just a row on the day's glass sheet with a hairline
 * between rows. Unread mail gets a blue dot in the left margin, a bold sender and an accent-coloured time; read mail is
 * plain. With several accounts, the account shows as a small coloured dot and its name next to the time, nothing louder.
 */
@Composable
fun ListRow(
    m: MailItem, account: Account?, showAccount: Boolean, d: RowDensity,
    shape: androidx.compose.ui.graphics.Shape, divider: Boolean, onClick: () -> Unit,
) {
    val unread = !m.seen
    val cs = MaterialTheme.colorScheme
    val dark = isDarkGlass()
    val sheet = if (dark) Color.White.copy(alpha = 0.065f) else Color.White.copy(alpha = 0.72f)
    val hair = cs.onSurface.copy(alpha = if (dark) 0.12f else 0.10f)
    val main = cs.onSurface
    val sub = cs.onSurfaceVariant
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Hairlines start where the text does, as in iOS lists.
    val textStart = 20.dp + (d.avatar?.let { it + 12.dp } ?: 0.dp)
    val tagged = showAccount && account != null
    Row(
        Modifier.fillMaxWidth().clip(shape).background(sheet)
            .drawBehind {
                if (divider) drawLine(hair, androidx.compose.ui.geometry.Offset(with(density) { textStart.toPx() }, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), strokeWidth = 1f)
            }
            .tap(onClick).padding(end = 16.dp, top = d.pad, bottom = d.pad),
        verticalAlignment = if (d.oneLine) Alignment.CenterVertically else Alignment.Top,
    ) {
        Box(Modifier.width(20.dp).then(if (d.oneLine) Modifier else Modifier.padding(top = 6.dp)), contentAlignment = Alignment.Center) {
            if (unread) Box(Modifier.size(9.dp).clip(CircleShape).background(cs.primary))
        }
        d.avatar?.let { Box(Modifier.padding(end = 12.dp)) { Avatar(m.fromName, m.fromAddr, it) } }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    m.fromName, if (d.oneLine) Modifier.widthIn(max = 130.dp) else Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    style = if (d == RowDensity.Compact || d.oneLine) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
                )
                if (d.oneLine) Text(
                    m.subject, Modifier.padding(start = 10.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = sub,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (m.flagged) Icon(Icons.Filled.Star, "Starred", Modifier.padding(start = 6.dp).size(14.dp), tint = Color(0xFFF4B400))
                if (tagged) {
                    Box(Modifier.padding(start = 8.dp).size(7.dp).clip(CircleShape).background(Color(account!!.color)))
                    if (!d.oneLine) Text(
                        account.tag, Modifier.padding(start = 4.dp).widthIn(max = 90.dp), style = MaterialTheme.typography.labelMedium,
                        color = sub, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    TextUtil.listDate(m.date), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                    color = if (unread) cs.primary else sub,
                )
            }
            if (!d.oneLine) {
                Text(
                    m.subject, maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    style = if (d == RowDensity.Compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                )
                if (d.snippetLines > 0 && !m.snippet.isNullOrBlank()) Text(
                    m.snippet, maxLines = d.snippetLines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = sub,
                )
            }
        }
    }
}

/** Row sizes for the message list (Settings → Appearance → Message list). */
enum class RowDensity(
    val id: String, val label: String,
    val avatar: androidx.compose.ui.unit.Dp?, val pad: androidx.compose.ui.unit.Dp, val corner: androidx.compose.ui.unit.Dp,
    val gap: androidx.compose.ui.unit.Dp, val snippetLines: Int, val oneLine: Boolean = false,
) {
    Comfortable("comfortable", "Comfortable", 46.dp, 16.dp, 28.dp, 10.dp, 2),
    Default("default", "Default", 40.dp, 12.dp, 24.dp, 7.dp, 1),
    Compact("compact", "Compact", 30.dp, 8.dp, 18.dp, 4.dp, 0),
    Minimal("minimal", "Minimal", null, 10.dp, 16.dp, 3.dp, 0, oneLine = true);

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: Default }
}

/**
 * One message on a pane of glass. Unread: a clearer, raised pane, bold sender and subject, an accent dot and date.
 * Read: a fainter pane and dimmer text. In the unified inbox a short rounded bar in the account's colour sits inside
 * the pane's left edge and the account's tag sits by the date, so you can tell accounts apart.
 */
@Composable
fun MailRow(m: MailItem, account: Account?, showAccount: Boolean, d: RowDensity = RowDensity.Default, onClick: () -> Unit) {
    val unread = !m.seen
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(d.corner)
    val main = if (unread) cs.onSurface else cs.onSurface.copy(alpha = 0.68f)
    val sub = if (unread) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.7f)
    val tagged = showAccount && account != null
    Row(
        Modifier.fillMaxWidth().glassCard(shape, d.corner, strong = unread).tap(onClick).height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Account marker: inset and rounded, so the pane's corners don't cut it.
        Box(
            Modifier.padding(start = 7.dp).width(4.dp).fillMaxHeight().padding(vertical = (d.pad + 4.dp).coerceAtMost(18.dp)).clip(CircleShape)
                .background(if (tagged) Color(account!!.color) else Color.Transparent),
        )
        if (d.oneLine) {
            Row(Modifier.weight(1f).padding(start = 9.dp, end = 14.dp, top = d.pad, bottom = d.pad), verticalAlignment = Alignment.CenterVertically) {
                if (unread) Box(Modifier.padding(end = 8.dp).size(7.dp).clip(CircleShape).background(cs.primary))
                Text(
                    m.fromName, Modifier.widthIn(max = 120.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    m.subject, Modifier.padding(start = 10.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = sub,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium,
                )
                if (m.flagged) Icon(Icons.Filled.Star, "Starred", Modifier.padding(start = 6.dp).size(14.dp), tint = Color(0xFFF4B400))
                if (tagged) Box(Modifier.padding(start = 8.dp).size(8.dp).clip(CircleShape).background(Color(account!!.color)))
                Text(
                    TextUtil.listDate(m.date), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal, color = if (unread) cs.primary else sub,
                )
            }
            return@Row
        }
        Row(Modifier.weight(1f).padding(start = 7.dp, end = 14.dp, top = d.pad, bottom = d.pad), verticalAlignment = Alignment.CenterVertically) {
            d.avatar?.let { Avatar(m.fromName, m.fromAddr, it) }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        m.fromName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                        style = if (d == RowDensity.Compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
                    )
                    if (tagged) AccountTag(account!!, Modifier.padding(start = 6.dp))
                    Text(
                        TextUtil.listDate(m.date), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                        color = if (unread) cs.primary else sub,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        m.subject, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, color = main,
                        fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                        style = if (d == RowDensity.Compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                    )
                    if (m.flagged) Icon(Icons.Filled.Star, "Starred", Modifier.padding(start = 6.dp).size(16.dp), tint = Color(0xFFF4B400))
                    if (unread) Box(Modifier.padding(start = 8.dp).size(8.dp).clip(CircleShape).background(cs.primary))
                }
                if (d.snippetLines > 0 && !m.snippet.isNullOrBlank()) Text(
                    m.snippet, Modifier.padding(top = if (d.snippetLines > 1) 2.dp else 0.dp),
                    maxLines = d.snippetLines, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = sub,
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
