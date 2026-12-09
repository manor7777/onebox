package app.onebox.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.FolderKind
import app.onebox.data.MailItem
import app.onebox.data.TextUtil
import app.onebox.mail.Body
import app.onebox.mail.Imap
import app.onebox.mail.Mail
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch

private sealed interface Loaded {
    data object Loading : Loaded
    data class Ok(val body: Body) : Loaded
    data class Failed(val message: String) : Loaded
}

@Composable
fun MessageScreen(
    key: String, onBack: () -> Unit,
    onReply: (MailItem, String, Boolean) -> Unit, onForward: (MailItem, String) -> Unit,
) {
    val hz = remember { HazeState() }
    val scope = rememberCoroutineScope()
    val inbox by Mail.inbox.collectAsStateWithLifecycle()
    val lists by Mail.folderLists.collectAsStateWithLifecycle()
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    // Keep the item even after it leaves the lists (archived from here), so the page doesn't blank out while closing.
    var item by remember { mutableStateOf(Mail.find(key)) }
    LaunchedEffect(inbox, lists) { Mail.find(key)?.let { item = it } }
    LaunchedEffect(key) { if (item == null) item = Mail.byKey(key) }
    val m = item
    var loaded by remember { mutableStateOf<Loaded>(Loaded.Loading) }
    LaunchedEffect(m?.key) {
        if (m != null) loaded = try { Loaded.Ok(Mail.open(m)) } catch (e: Exception) { Loaded.Failed(Imap.friendly(e)) }
    }
    val account = m?.let { x -> accounts.firstOrNull { it.id == x.accountId } }
    val folderKind = m?.let { x -> Mail.folders.value[x.accountId]?.firstOrNull { it.fullName == x.folder }?.kind }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GlassHeaderPage(
            hz,
            header = {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(hz, Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    if (m != null) {
                        Row(Modifier.glass(hz).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (folderKind == FolderKind.Inbox) HeaderAction(Icons.Outlined.Archive, "Archive") { scope.launch { Mail.archive(m) }; onBack() }
                            HeaderAction(Icons.Outlined.Delete, "Delete") { scope.launch { Mail.delete(m) }; onBack() }
                            HeaderAction(Icons.Outlined.MarkEmailUnread, "Mark unread") { scope.launch { Mail.setSeen(m, false) }; onBack() }
                            HeaderAction(if (m.flagged) Icons.Filled.Star else Icons.Outlined.StarOutline, if (m.flagged) "Unstar" else "Star",
                                tint = if (m.flagged) Color(0xFFF4B400) else null) { scope.launch { Mail.setFlagged(m, !m.flagged) } }
                        }
                    }
                }
            },
        ) { headerH ->
            Column(
                Modifier.fillMaxSize().haze(hz).verticalScroll(rememberScrollState())
                    .padding(top = headerH + 8.dp, start = 16.dp, end = 16.dp)
                    .navigationBarsPadding().padding(bottom = 24.dp),
            ) {
                if (m == null) {
                    Text("This message is no longer available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@Column
                }
                Text(m.subject, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                // Which of your accounts this came to.
                if (account != null) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    AccountTag(account)
                    Text(
                        "to ${account.email}", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(m.fromName, m.fromAddr, 44.dp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(m.fromName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(m.fromAddr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(TextUtil.fullDate(m.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m.to.isNotBlank()) Text(
                    "To: ${m.to}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(16.dp))
                when (val l = loaded) {
                    Loaded.Loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    is Loaded.Failed -> Text(l.message, color = MaterialTheme.colorScheme.error)
                    is Loaded.Ok -> {
                        MessageBody(hz, l.body)
                        if (l.body.attachments.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            l.body.attachments.forEach { name ->
                                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    androidx.compose.material3.Icon(Icons.Outlined.AttachFile, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(name, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text("Open attachments in your provider's web mail for now.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassPillButton(hz, Icons.AutoMirrored.Outlined.Reply, "Reply") { onReply(m, l.body.plain, false) }
                            if (m.to.contains(',')) GlassPillButton(hz, Icons.AutoMirrored.Outlined.ReplyAll, "All") { onReply(m, l.body.plain, true) }
                            GlassPillButton(hz, Icons.AutoMirrored.Outlined.Forward, "Forward") { onForward(m, l.body.plain) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color? = null, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).tap(onClick), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(icon, label, Modifier.size(22.dp), tint = tint ?: MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * The mail itself, on a white card (most HTML mail assumes a white page) in a WebView with JavaScript off. Remote
 * images are blocked until you ask for them, so senders can't tell when you opened their mail.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MessageBody(hz: HazeState, body: Body) {
    val html = body.html
    var images by remember { mutableStateOf(false) }
    val hasImages = html != null && html.contains("<img", ignoreCase = true)
    if (hasImages && !images) {
        GlassPillButton(hz, Icons.Outlined.Image, "Show images", Modifier.padding(bottom = 10.dp)) { images = true }
    }
    val doc = remember(body) {
        val css = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>" +
            "body{margin:0;padding:14px;font-family:sans-serif;font-size:15px;line-height:1.45;color:#202124;background:#fff;word-wrap:break-word;overflow-wrap:anywhere}" +
            "img{max-width:100%!important;height:auto!important}table{max-width:100%!important}pre{white-space:pre-wrap}a{color:#1a73e8}</style>"
        css + (html ?: TextUtil.plainToHtml(body.text.orEmpty()))
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color.White),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkImage = true
                setBackgroundColor(android.graphics.Color.WHITE)
                isVerticalScrollBarEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        return true
                    }
                }
                loadDataWithBaseURL(null, doc, "text/html", "utf-8", null)
            }
        },
        // Unblocking fetches the images already in the page.
        update = { wv -> if (wv.settings.blockNetworkImage == images) wv.settings.blockNetworkImage = !images },
    )
}
