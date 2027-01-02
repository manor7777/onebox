package app.onebox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.DraftFile
import app.onebox.data.FolderRef
import app.onebox.data.People
import app.onebox.data.Person
import app.onebox.data.Reply
import app.onebox.data.SavedDraft
import app.onebox.data.TextUtil
import app.onebox.mail.OutAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.onebox.mail.Mail
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MAX_ATTACH_BYTES = 20L * 1024 * 1024

private fun sizeText(b: Long) = if (b < 1024) "$b B" else if (b < 1024 * 1024) "${b / 1024} KB" else "%.1f MB".format(b / 1048576.0)

/** A picked file's name and type. */
private fun describe(ctx: android.content.Context, uri: android.net.Uri): Pair<String, String> {
    var name = "attachment"
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let { name = it } }
    }
    return name to (ctx.contentResolver.getType(uri) ?: "application/octet-stream")
}

/**
 * Writing a message. What is written is kept as a draft on the phone every couple of seconds and on leaving, so closing the page,
 * turning the phone or a failed send never loses it. Sending or discarding removes the draft.
 */
@Composable
fun ComposeScreen(draft: Draft, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    val start = remember {
        Mail.drafts.get(draft.id) ?: SavedDraft(
            draft.id, draft.accountId ?: accounts.firstOrNull()?.id, draft.to, draft.cc, draft.subject,
            TextUtil.plainToEditorHtml(draft.body), draft.inReplyTo, draft.references,
        )
    }
    var fromId by remember { mutableStateOf(start.accountId?.takeIf { id -> accounts.any { it.id == id } } ?: accounts.firstOrNull()?.id) }
    var to by remember { mutableStateOf(start.to) }
    var cc by remember { mutableStateOf(start.cc) }
    var showCc by remember { mutableStateOf(start.cc.isNotBlank()) }
    var subject by remember { mutableStateOf(start.subject) }
    val editor = remember { EditorState() }
    val files = remember { mutableStateListOf<DraftFile>().apply { addAll(start.files) } }
    var sending by remember { mutableStateOf(false) }
    var attaching by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val from = accounts.firstOrNull { it.id == fromId }
    val keeper = remember { DraftKeeper(start) }

    fun now(html: String) = start.copy(accountId = fromId, to = to, cc = if (showCc) cc else "", subject = subject, html = html, files = files.toList())
    /** The text as it is now; what it last was if the editor isn't ready or is already gone. */
    suspend fun written(): SavedDraft { kotlinx.coroutines.withTimeoutOrNull(1_500) { editor.html() }?.let { keeper.read(it) }; return now(keeper.html) }

    LaunchedEffect(Unit) {
        while (true) {
            keeper.save(written())
            kotlinx.coroutines.delay(if (keeper.ready) 2_000 else 200)
        }
    }
    // Leaving the app or turning the phone: at once, without waiting for the editor.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { val d = now(keeper.html); Mail.scope.launch { keeper.save(d) } }
    val open = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    DisposableEffect(Unit) { onDispose { open.set(false); val d = now(keeper.html); Mail.scope.launch { keeper.save(d) } } }

    fun close() {
        scope.launch {
            if (!sending && keeper.save(written())) Mail.messages.tryEmit("Saved in Drafts")
            onClose()
        }
    }
    androidx.activity.compose.BackHandler { close() }

    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { uris ->
        attaching = true
        scope.launch {
            try {
                for (u in uris) {
                    val f = withContext(Dispatchers.IO) {
                        runCatching {
                            val (name, mime) = describe(ctx, u)
                            ctx.contentResolver.openInputStream(u)!!.use { Mail.drafts.attach(draft.id, name, mime, MAX_ATTACH_BYTES - files.sumOf { it.size }, it) }
                        }
                    }
                    val got = f.getOrNull()
                    if (got == null) { error = if (f.isSuccess) "Attachments can be 20 MB in all." else "Couldn't read that file."; break }
                    files += got
                }
            } finally { attaching = false }
        }
    }

    fun send() {
        val a = from ?: return
        val bad = Reply.invalidAddresses(to) + Reply.invalidAddresses(if (showCc) cc else "")
        if (to.isBlank() || bad.isNotEmpty()) { error = if (to.isBlank()) "Add at least one recipient." else "Check this address: ${bad.first()}"; return }
        sending = true; error = null
        scope.launch {
            val d = written()
            // Goes on if the page is closed meanwhile. The draft stays until the mail has been sent.
            val e = Mail.scope.async {
                keeper.save(d, force = true)
                val html = "<div>" + d.html + "</div>"
                val e = try {
                    val out = d.files.map { f -> OutAttachment(f.name, f.mime, Mail.drafts.file(d.id, f).readBytes()) }
                    Mail.send(a, tidy(d.to), tidy(d.cc), d.subject, TextUtil.htmlToText(html), d.inReplyTo, d.references, html, out)
                } catch (e: java.io.IOException) { "Couldn't read an attachment. Remove it and attach it again." }
                if (e == null) keeper.discard()
                if (!open.get()) Mail.messages.tryEmit(if (e == null) "Sent" else "Not sent, kept in Drafts. $e")
                e
            }.await()
            sending = false
            if (e == null) {
                Mail.messages.tryEmit("Sent")
                onClose()
            } else error = e
        }
    }

    ScrollPage(
        "Compose", ::close, backIcon = Icons.Outlined.Close, backLabel = "Close and keep as a draft",
        actions = {
            SquareButton(Icons.Outlined.Delete, "Discard") { if (!sending) confirmDiscard = true }
            SolidButton(if (sending) "Sending…" else "Send", enabled = !sending && !attaching && from != null) { send() }
        },
    ) {
        if (accounts.size > 1) {
            Eyebrow("From")
            Wrap { accounts.forEach { a -> ChoiceChip(a.id == fromId, "${a.tag} · ${a.email}") { fromId = a.id } } }
        } else if (from != null) Small("From ${from.email}")
        AddressField(to, { to = it }, "To", trailing = { if (!showCc) TextAction("Cc") { showCc = true } })
        if (showCc) AddressField(cc, { cc = it }, "Cc")
        Field(subject, { subject = it }, "Subject", KeyboardType.Text, capitalize = true)
        // The toolbar and the text are one box.
        Column(Modifier.fillMaxWidth().panel(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            EditorToolbar(editor)
            Hairline()
            RichEditor(editor, start.html, Modifier.fillMaxWidth().height(340.dp))
        }
        if (files.isNotEmpty()) Column(Modifier.fillMaxWidth().panel()) {
            files.forEachIndexed { i, f ->
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.AttachFile, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Small(sizeText(f.size))
                    }
                    IconButton({ files.remove(f) }) { Icon(Icons.Outlined.Close, "Remove ${f.name}", Modifier.size(20.dp)) }
                }
            }
        }
        LineButton(if (attaching) "Attaching…" else "Attach files", icon = Icons.Outlined.AttachFile, enabled = !attaching && !sending) { picker.launch("*/*") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }

    if (confirmDiscard) PlainDialog(
        "Discard this message?", { confirmDiscard = false },
        buttons = {
            LineButton("Keep writing") { confirmDiscard = false }
            SolidButton("Discard") { confirmDiscard = false; scope.launch { keeper.discard(); onClose() } }
        },
    ) { Text("What you wrote is deleted from this phone.") }
}

/** Without the comma that a chosen suggestion leaves at the end. */
private fun tidy(field: String) = field.split(',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

/** Saves one draft as it changes, and makes sure a late save can't bring it back once it was sent or discarded. */
private class DraftKeeper(start: SavedDraft) {
    private val lock = Mutex()
    private var over = false
    private var saved = Mail.drafts.get(start.id)
    private var last = start
    /** The editor has answered: [html] is its own version of the text (it may write the same HTML a little differently). */
    @Volatile var ready = false; private set
    @Volatile var html = start.html; private set

    fun read(now: String) {
        if (!ready) { last = last.copy(html = now); ready = true }
        html = now
    }

    /** Saves [d] if something changed. One with nothing left in it is removed. True if there is a saved draft now. */
    suspend fun save(d: SavedDraft, force: Boolean = false): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            if (over) return@withLock false
            if (force || d != last) runCatching {
                if (d.isBlank) { Mail.drafts.delete(d.id); saved = null }
                else d.copy(updatedAt = System.currentTimeMillis()).let { Mail.drafts.save(it); saved = it }
                last = d
            }
            saved != null
        }
    }

    suspend fun discard() = withContext(Dispatchers.IO + NonCancellable) { lock.withLock { over = true; Mail.drafts.delete(last.id) } }
}

/** A field for addresses, suggesting people from your mail as you type. */
@Composable
private fun AddressField(value: String, onChange: (String) -> Unit, label: String, trailing: (@Composable () -> Unit)? = null) {
    val recent by Mail.prefs.recipients.collectAsStateWithLifecycle()
    // Worked out away from the drawing thread: it reads every list on the phone.
    val people by produceState(emptyList<Person>(), value, recent) {
        this.value = withContext(Dispatchers.Default) {
            People.suggest(value, recent, Mail.inbox.value + Mail.folderLists.value.filterKeys { it != FolderRef.unifiedSpam.key }.values.flatten(), Mail.accounts.value.map { it.email }.toSet())
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Field(value, onChange, label, KeyboardType.Email, trailing = trailing)
        if (people.isNotEmpty()) Column(Modifier.fillMaxWidth().panel(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            people.forEachIndexed { i, p ->
                if (i > 0) Hairline()
                Column(
                    Modifier.fillMaxWidth().clickable { onChange(People.complete(value, p.address)) }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(p.name.ifEmpty { p.address }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.name.isNotEmpty()) Small(p.address, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, type: KeyboardType,
    capitalize: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    visual: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    supporting: String? = null, onSearch: (() -> Unit)? = null,
) {
    // Keeps the cursor itself, so text filled in from outside (a suggestion) leaves it at the end.
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    OutlinedTextField(
        field, { field = it; if (it.text != value) onChange(it.text) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        shape = MaterialTheme.shapes.small, trailingIcon = trailing, visualTransformation = visual,
        supportingText = supporting?.let { s -> { Text(s) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = type, autoCorrectEnabled = false, imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Default,
            capitalization = if (capitalize) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
        ),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSearch?.invoke() }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}
