package app.onebox.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.NotificationsOff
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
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
import app.onebox.data.Quiet
import app.onebox.mail.Imap
import app.onebox.mail.Mail
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Loaded {
    data object Loading : Loaded
    data class Ok(val body: Body) : Loaded
    data class Failed(val message: String) : Loaded
}

/** Folders whose mail can go back to the inbox. (Spam says "Not spam".) */
private val movable = setOf(FolderKind.Archive, FolderKind.All, FolderKind.Trash, FolderKind.Other)

@Composable
fun MessageScreen(
    key: String, onBack: () -> Unit,
    onReply: (MailItem, String, Boolean) -> Unit, onForward: (MailItem, String) -> Unit,
) {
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

    ScrollPage(
        title = null, onBack = onBack, spacing = 0.dp,
        actions = {
            if (m != null) {
                if (folderKind == FolderKind.Inbox) SquareButton(Icons.Outlined.Archive, "Archive") { Mail.archive(m); onBack() }
                if (folderKind == FolderKind.Spam) SquareButton(Icons.Outlined.MoveToInbox, "Not spam") {
                    Mail.notSpam(m)
                    onBack()
                }
                if (folderKind in movable) SquareButton(Icons.Outlined.MoveToInbox, "Move to inbox") { Mail.toInbox(m); onBack() }
                SquareButton(Icons.Outlined.Delete, "Delete") { Mail.delete(m); onBack() }
                SquareButton(Icons.Outlined.MarkEmailUnread, "Mark unread") { Mail.setSeen(m, false); onBack() }
                SquareButton(if (m.flagged) Icons.Filled.Star else Icons.Outlined.StarOutline, if (m.flagged) "Unstar" else "Star", on = m.flagged) {
                    Mail.setFlagged(m, !m.flagged)
                }
            }
        },
    ) {
        if (m == null) Text("This message is no longer available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Message(m, account, loaded, folderKind == FolderKind.Spam, onBack, onReply, onForward)
    }
}

@Composable
private fun ColumnScope.Message(
    m: MailItem, account: app.onebox.data.Account?, loaded: Loaded, spam: Boolean, onBack: () -> Unit,
    onReply: (MailItem, String, Boolean) -> Unit, onForward: (MailItem, String) -> Unit,
) {
    Text(m.subject, style = MaterialTheme.typography.headlineSmall)
    // Which of your accounts this came to.
    if (account != null) Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        AccountTag(account)
        Small("to ${account.email}", Modifier.padding(start = 8.dp), maxLines = 1)
    }
    Hairline(Modifier.padding(vertical = 16.dp))
    val quiet = m.fromAddr.trim().lowercase() in Mail.prefs.quietSenders.collectAsStateWithLifecycle().value
    val quietSubject = Quiet.isQuiet(m.fromAddr, m.subject, emptySet(), Mail.prefs.quietSubjects.collectAsStateWithLifecycle().value)
    val new by produceState(false, m.key) { value = !spam && Mail.isNewSender(m) }
    var aboutSender by remember { mutableStateOf(false) }
    if (aboutSender) SenderDialog(m, quiet, sweepable = !spam, onClose = { aboutSender = false }, onSwept = { aboutSender = false; onBack() })
    // Tap the sender for what can be done about them.
    Row(Modifier.clickable(onClickLabel = "Options for this sender", role = androidx.compose.ui.semantics.Role.Button) { aboutSender = true }, verticalAlignment = Alignment.CenterVertically) {
        Avatar(m.fromName, 44.dp)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.fromName, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (quiet || quietSubject) androidx.compose.material3.Icon(Icons.Outlined.NotificationsOff, "Quiet: no notifications", Modifier.padding(start = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.material3.Icon(Icons.Outlined.ExpandMore, null, Modifier.padding(start = 2.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Small(m.fromAddr, maxLines = 1)
        }
        Text(TextUtil.fullDate(m.date), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (new) Small("New sender: no earlier mail from this address.", Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.primary)
    if (m.to.isNotBlank()) Small("To: ${m.to}", Modifier.padding(top = 10.dp), maxLines = 2)
    if (!spam && loaded is Loaded.Ok) {
        val code by produceState<String?>(null, m.key) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Mail.codeIn(m) } }
        code?.let { CopyCode(it, Modifier.padding(top = 14.dp)) }
    }
    // Not for spam: answering a spammer's list only tells them the address is read.
    if (!spam) (loaded as? Loaded.Ok)?.let { UnsubscribeRow(m, it.body) }
    Spacer(Modifier.height(16.dp))
    when (val l = loaded) {
        Loaded.Loading -> LoadingLine()
        is Loaded.Failed -> Text(l.message, color = MaterialTheme.colorScheme.error)
        is Loaded.Ok -> {
            MessageBody(l.body, m.fromAddr)
            if (l.body.attachments.isNotEmpty()) {
                Eyebrow("Attachments", Modifier.padding(top = 26.dp, bottom = 12.dp))
                Column(Modifier.fillMaxWidth().panel()) {
                    l.body.attachments.forEachIndexed { i, att -> if (i > 0) Hairline(); AttachmentRow(m, att) }
                }
            }
            Spacer(Modifier.height(20.dp))
            Wrap {
                SolidButton("Reply", icon = Icons.AutoMirrored.Outlined.Reply) { onReply(m, l.body.plain, false) }
                if (Reply.allCc(m, listOfNotNull(account?.email, account?.username)).isNotEmpty()) LineButton("Reply all", icon = Icons.AutoMirrored.Outlined.ReplyAll) { onReply(m, l.body.plain, true) }
                LineButton("Forward", icon = Icons.AutoMirrored.Outlined.Forward) { onForward(m, l.body.plain) }
            }
        }
    }
}

/** What can be done about a sender: no more notifications, and clearing their mail out of the inbox. */
@Composable
private fun SenderDialog(m: MailItem, quiet: Boolean, sweepable: Boolean, onClose: () -> Unit, onSwept: () -> Unit) {
    var looking by remember { mutableStateOf(sweepable) }
    val theirs by produceState<List<MailItem>?>(null) { if (sweepable) value = Mail.fromSender(m); looking = false }
    PlainDialog(m.fromName, onClose, buttons = { SolidButton("Done", onClick = onClose) }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Small(m.fromAddr)
            SwitchRow("Quiet", "All their mail still arrives, without a notification.", quiet) { Mail.prefs.setQuiet(m.fromAddr, it) }
            if (!quiet) QuietSubjects(m, theirs)
            if (sweepable) {
                val n = theirs?.size ?: 0
                LineButton(
                    when { looking -> "Counting their mail…"; n == 1 -> "Archive 1 message"; n > 1 -> "Archive all $n messages"; else -> "Archive all" },
                    icon = Icons.Outlined.Archive, enabled = n > 0,
                ) { theirs?.let(Mail::sweep); onSwept() }
                Small(
                    when {
                        looking || n > 0 -> "Everything from this address in the inbox of this account. Starred mail stays."
                        theirs == null -> "The mail server can't be reached right now."
                        else -> "Nothing from this address is in the inbox, apart from starred mail."
                    },
                )
            }
        }
    }
}

/** Quiet for some of a sender's mail only, by words in the subject. [theirs] is their mail in the inbox, to show what the words would match. */
@Composable
internal fun QuietSubjects(m: MailItem, theirs: List<MailItem>?) {
    val sender = m.fromAddr.trim().lowercase()
    val rules = Mail.prefs.quietSubjects.collectAsStateWithLifecycle().value.filter { Quiet.senderOf(it) == sender }.sorted()
    var words by androidx.compose.runtime.saveable.rememberSaveable(m.key) { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rules.isNotEmpty()) Column {
            Small("Quiet when the subject has:")
            for (r in rules) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Quiet.wordsOf(r), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                androidx.compose.material3.IconButton({ Mail.prefs.setQuietSubject(r, false) }) { androidx.compose.material3.Icon(Icons.Outlined.Close, "Remove ${Quiet.wordsOf(r)}", Modifier.size(20.dp)) }
            }
        }
        val w = words
        if (w == null) LineButton(if (rules.isEmpty()) "Quiet by subject" else "Add a subject", icon = Icons.Outlined.NotificationsOff) { words = Quiet.suggest(m.subject) }
        else {
            val rule = Quiet.rule(sender, w)
            Field(w, { words = it }, "Words in the subject", androidx.compose.ui.text.input.KeyboardType.Text)
            val n = theirs?.count { Quiet.hits(it.subject, w) }
            Small(
                when {
                    rule == null -> "At least ${Quiet.MIN} letters."
                    !Quiet.hits(m.subject, w) -> "This message's subject doesn't have these words."
                    n != null && theirs.size > 1 -> "Matches $n of their ${theirs.size} messages in your inbox. The rest still notify you."
                    else -> "Only mail with these words together in the subject is quiet. The rest still notifies you."
                },
            )
            Wrap {
                SolidButton("Make quiet", enabled = rule != null) { rule?.let { Mail.prefs.setQuietSubject(it, true) }; words = null }
                TextAction("Cancel") { words = null }
            }
        }
    }
}

/** For mail from a list: leaves it with one tap and a confirmation, by the list's one-click address, an email, or its web page. */
@Composable
private fun UnsubscribeRow(m: MailItem, body: Body) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val how by produceState<app.onebox.data.Unsubscribe?>(null, m.key) { value = Mail.unsubscribeOf(m, body) }
    var asking by remember { mutableStateOf(false) }
    var state by androidx.compose.runtime.saveable.rememberSaveable(m.key) { mutableStateOf("") }
    val u = how ?: return
    fun openPage() { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Small(
            when (state) { "" -> "Mailing list"; "busy" -> "Unsubscribing…"; "done" -> "Asked to unsubscribe. It can take a few days."; else -> state },
            Modifier.weight(1f), color = if (state in listOf("", "busy", "done")) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
        if (state != "busy" && state != "done") TextAction("Unsubscribe") { asking = true }
    }
    if (asking) {
        val byMail = u.oneClick == null && u.mail != null
        val site = remember(u) { Uri.parse(u.oneClick ?: u.page ?: "").host.orEmpty() }
        PlainDialog(
            "Unsubscribe from ${m.fromName}?", { asking = false },
            buttons = {
                LineButton("Cancel") { asking = false }
                // If asking didn't work, the web page is what is left to try.
                if (state.isNotEmpty() && u.page != null) LineButton("Open web page") { asking = false; openPage() }
                SolidButton(if (u.oneClick == null && !byMail) "Open web page" else "Unsubscribe") {
                    asking = false
                    if (u.oneClick == null && !byMail) openPage() else {
                        state = "busy"
                        scope.launch { state = Mail.unsubscribe(m, u) ?: "done" }
                    }
                }
            },
        ) {
            Text(
                when {
                    u.oneClick != null -> "Onebox asks $site to take you off this list."
                    byMail -> "Onebox sends an email to ${u.mail!!.to} from ${Mail.account(m.accountId)?.email ?: "your account"}, asking to take you off this list."
                    else -> "This list can only be left on its web page. It opens in your browser: $site"
                },
            )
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
        Modifier.fillMaxWidth().clickable { run(::open) }.heightIn(min = 56.dp).padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else androidx.compose.material3.Icon(Icons.Outlined.AttachFile, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(att.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sz = sizeLabel(att.size)
            if (sz.isNotEmpty()) Small(sz)
        }
        Box(Modifier.size(44.dp).clickable { run { f -> pending = f; saver.launch(att.name) } }, contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(Icons.Outlined.Download, "Save", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The mail itself, in a WebView with JavaScript off. In dark mode the card is dark and WebView darkens the mail
 * (backgrounds and text are recoloured, photos are left alone), like Gmail; "Original colours" shows it as sent.
 * Remote images are blocked until you ask for them, so senders can't tell when you opened their mail.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MessageBody(body: Body, fromAddr: String) {
    // Out for good, so they stay blocked when you show the images.
    val clean = remember(body) { body.html?.let(app.onebox.data.Trackers::strip) }
    val html = clean?.html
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
        Wrap(Modifier.padding(bottom = 12.dp)) {
            if (hasImages && !images) LineButton("Show images", icon = Icons.Outlined.Image) { tapped = true }
            else if (offerAlways) LineButton("Always from sender", icon = Icons.Outlined.Image) { Mail.prefs.setTrusted(sender, true) }
            if (darkUi) LineButton(if (original) "Dark" else "Original colours", icon = if (original) Icons.Outlined.DarkMode else Icons.Outlined.LightMode) { original = !original }
        }
    }
    val trackers = clean?.count ?: 0
    if (trackers > 0) Small(if (trackers == 1) "1 tracker blocked" else "$trackers trackers blocked", Modifier.padding(bottom = 12.dp))
    val doc = remember(body, dark, images) {
        val css = "<meta name=\"viewport\" content=\"width=device-width\"><style>" +
            app.onebox.data.MailHtml.CSS + "</style>"
        // A content policy as the very first thing in the page: nothing from the mail can fetch styles, fonts, frames or
        // scripts from the web, and images only once you allowed them. (Blocking images alone leaves those open to trackers.)
        val csp = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; font-src data:; img-src data: cid:" +
            (if (images) " https: http:" else "") + "\"><meta name=\"referrer\" content=\"no-referrer\">"
        csp + css + app.onebox.data.MailHtml.fit(html?.let { if (dark) TextUtil.stripColorScheme(it) else it } ?: TextUtil.plainToHtml(body.text.orEmpty()))
    }
    val cardColor = if (dark) Color(0xFF121212) else Color.White
    // Recreated when switching, because the WebView takes its light/dark theme from the context it is made with, and
    // showing images means loading the page again under the looser policy.
    key(dark, images) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().panel(cardColor),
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
    // A WebView that claims a switch and then refuses it only leaves the mail light.
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, dark)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(settings, if (dark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF)
        }
    }
}
