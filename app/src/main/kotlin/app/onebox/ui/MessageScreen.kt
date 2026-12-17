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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoveToInbox
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Attachment
import app.onebox.data.FolderKind
import app.onebox.data.MailItem
import app.onebox.data.Reply
import app.onebox.data.TextUtil
import app.onebox.mail.Body
import app.onebox.mail.Imap
import app.onebox.mail.Mail
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val ctx = androidx.compose.ui.platform.LocalContext.current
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
                            if (folderKind == FolderKind.Spam) HeaderAction(Icons.Outlined.MoveToInbox, "Not spam") {
                                scope.launch { Mail.notSpam(m) }
                                android.widget.Toast.makeText(ctx, "Moved to the inbox", android.widget.Toast.LENGTH_SHORT).show()
                                onBack()
                            }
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
                    .padding(top = headerH + ScrimFade + 6.dp, start = 16.dp, end = 16.dp)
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
                        MessageBody(hz, l.body, m.fromAddr)
                        if (l.body.attachments.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            l.body.attachments.forEach { att -> AttachmentRow(m, att) }
                        }
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassPillButton(hz, Icons.AutoMirrored.Outlined.Reply, "Reply") { onReply(m, l.body.plain, false) }
                            if (Reply.allCc(m, listOfNotNull(account?.email, account?.username)).isNotEmpty()) GlassPillButton(hz, Icons.AutoMirrored.Outlined.ReplyAll, "All") { onReply(m, l.body.plain, true) }
                            GlassPillButton(hz, Icons.AutoMirrored.Outlined.Forward, "Forward") { onForward(m, l.body.plain) }
                        }
                    }
                }
            }
        }
    }
}

private fun sizeLabel(b: Long) = when {
    b < 0 -> ""
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "${b / 1024} KB"
    else -> "%.1f MB".format(b / 1048576.0)
}

/** One attachment: tap to download and open it with another app, or the save button to keep a copy. */
@Composable
private fun AttachmentRow(m: MailItem, att: Attachment) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<java.io.File?>(null) }
    val saver = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(att.mime.ifBlank { "application/octet-stream" }),
    ) { uri ->
        val f = pending
        if (uri != null && f != null) scope.launch {
            val ok = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } } }.isSuccess
            }
            android.widget.Toast.makeText(ctx, if (ok) "Saved" else "Couldn't save the file", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    fun run(then: (java.io.File) -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { then(Mail.downloadAttachment(m, att)) }
            catch (e: Exception) { android.widget.Toast.makeText(ctx, Imap.friendly(e), android.widget.Toast.LENGTH_LONG).show() }
            finally { busy = false }
        }
    }
    fun open(f: java.io.File) {
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, att.mime.ifBlank { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(intent) }
        catch (e: android.content.ActivityNotFoundException) { android.widget.Toast.makeText(ctx, "No app can open this file. Try Save.", android.widget.Toast.LENGTH_LONG).show() }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .tap { run(::open) }.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else androidx.compose.material3.Icon(Icons.Outlined.AttachFile, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(att.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sz = sizeLabel(att.size)
            if (sz.isNotEmpty()) Text(sz, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.size(44.dp).tap { run { f -> pending = f; saver.launch(att.name) } }, contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(Icons.Outlined.Download, "Save", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
 * The mail itself, in a WebView with JavaScript off. In dark mode the card is dark and WebView darkens the mail
 * (backgrounds and text are recoloured, photos are left alone), like Gmail; "Original colours" shows it as sent.
 * Remote images are blocked until you ask for them, so senders can't tell when you opened their mail.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MessageBody(hz: HazeState, body: Body, fromAddr: String) {
    val html = body.html
    val always by Mail.prefs.imagesAlways.collectAsStateWithLifecycle()
    val trusted by Mail.prefs.trustedSenders.collectAsStateWithLifecycle()
    val sender = fromAddr.trim().lowercase()
    var tapped by remember { mutableStateOf(false) }
    val images = tapped || always || sender in trusted
    var original by remember { mutableStateOf(false) }
    val darkUi = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val dark = darkUi && !original
    val hasImages = html != null && html.contains("<img", ignoreCase = true)
    // One image button at a time: "Show images", which once tapped becomes "Always from sender" (unless that's already
    // settled by the master switch or the sender is trusted).
    val offerAlways = hasImages && tapped && !always && sender !in trusted && sender.isNotEmpty()
    if ((hasImages && !images) || offerAlways || darkUi) {
        Row(Modifier.padding(bottom = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasImages && !images) GlassPillButton(hz, Icons.Outlined.Image, "Show images") { tapped = true }
            else if (offerAlways) GlassPillButton(hz, Icons.Outlined.Image, "Always from sender") { Mail.prefs.setTrusted(sender, true) }
            if (darkUi) GlassPillButton(
                hz, if (original) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                if (original) "Dark" else "Original colours",
            ) { original = !original }
        }
    }
    val doc = remember(body, dark, images) {
        val css = "<meta name=\"viewport\" content=\"width=device-width\"><style>" +
            "body{margin:0;padding:14px;font-family:sans-serif;font-size:15px;line-height:1.45;color:#202124;background:#fff;word-wrap:break-word;overflow-wrap:break-word}" +
            // break-word, not anywhere: "anywhere" lets a table column shrink to one letter (words stacked letter by letter).
            // A table wider than the phone is zoomed out to fit instead.
            "td,th{word-break:normal!important;overflow-wrap:normal!important}" +
            "img{max-width:100%!important;height:auto!important}pre{white-space:pre-wrap}a{color:#1a73e8}</style>"
        // A content policy as the very first thing in the page: nothing from the mail can fetch styles, fonts, frames or
        // scripts from the web, and images only once you allowed them. (Blocking images alone leaves those open to trackers.)
        val csp = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; font-src data:; img-src data: cid:" +
            (if (images) " https: http:" else "") + "\"><meta name=\"referrer\" content=\"no-referrer\">"
        csp + css + (html?.let { if (dark) TextUtil.stripColorScheme(it) else it } ?: TextUtil.plainToHtml(body.text.orEmpty()))
    }
    val cardColor = if (dark) Color(0xFF121212) else Color.White
    // Recreated when switching, because the WebView takes its light/dark theme from the context it is made with, and
    // showing images means loading the page again under the looser policy.
    key(dark, images) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cardColor),
            factory = { base ->
                val ctx = android.view.ContextThemeWrapper(base, if (dark) app.onebox.R.style.Theme_Onebox_MailDark else app.onebox.R.style.Theme_Onebox_MailLight)
                WebView(ctx).apply {
                    settings.javaScriptEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    // Fit to screen: mail laid out wider than the phone is scaled down to fit instead of scrolling sideways.
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.blockNetworkImage = !images
                    settings.blockNetworkLoads = !images
                    applyDarkMode(settings, dark)
                    setBackgroundColor(cardColor.toArgb())
                    isVerticalScrollBarEnabled = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            // Only a tap on a web or mail link opens anything: a page can't launch other apps or redirect by itself.
                            val scheme = request.url.scheme?.lowercase()
                            if (request.hasGesture() && (scheme == "http" || scheme == "https" || scheme == "mailto"))
                                runCatching { base.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            return true
                        }
                    }
                    loadDataWithBaseURL(null, doc, "text/html", "utf-8", null)
                }
            },
        )
    }
}

/** Android 13+: algorithmic darkening (needs the dark context theme). Android 12: the older force-dark switch. */
@Suppress("DEPRECATION")
private fun applyDarkMode(settings: android.webkit.WebSettings, dark: Boolean) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, dark)
    } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
        WebSettingsCompat.setForceDark(settings, if (dark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF)
    }
}
