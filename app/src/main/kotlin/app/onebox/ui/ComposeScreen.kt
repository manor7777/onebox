package app.onebox.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Reply
import app.onebox.data.TextUtil
import app.onebox.mail.OutAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.onebox.mail.Mail
import kotlinx.coroutines.launch

private const val MAX_ATTACH_BYTES = 20L * 1024 * 1024

private fun sizeText(b: Long) = if (b < 1024) "$b B" else if (b < 1024 * 1024) "${b / 1024} KB" else "%.1f MB".format(b / 1048576.0)

/** A file chosen to attach. */
private data class Picked(val uri: android.net.Uri, val name: String, val size: Long, val mime: String) {
    companion object {
        fun of(ctx: android.content.Context, uri: android.net.Uri): Picked {
            var name = "attachment"; var size = 0L
            runCatching {
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it)?.let { n -> name = n } }
                        c.getColumnIndex(android.provider.OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                    }
                }
            }
            return Picked(uri, name, size, ctx.contentResolver.getType(uri) ?: "application/octet-stream")
        }
    }
}

@Composable
fun ComposeScreen(draft: Draft, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val accounts by Mail.accounts.collectAsStateWithLifecycle()
    var fromId by remember { mutableStateOf(draft.accountId ?: accounts.firstOrNull()?.id) }
    var to by remember { mutableStateOf(draft.to) }
    var cc by remember { mutableStateOf(draft.cc) }
    var showCc by remember { mutableStateOf(draft.cc.isNotBlank()) }
    var subject by remember { mutableStateOf(draft.subject) }
    val editor = remember { EditorState() }
    val initialHtml = remember { TextUtil.plainToEditorHtml(draft.body) }
    val files = remember { mutableStateListOf<Picked>() }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val from = accounts.firstOrNull { it.id == fromId }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { uris ->
        for (u in uris) {
            if (files.any { it.uri == u }) continue
            val p = Picked.of(ctx, u)
            if (files.sumOf { it.size } + p.size > MAX_ATTACH_BYTES) { error = "Attachments can be 20 MB in all."; break }
            files += p
        }
    }

    fun send() {
        val a = from ?: return
        val bad = Reply.invalidAddresses(to) + Reply.invalidAddresses(if (showCc) cc else "")
        if (to.isBlank() || bad.isNotEmpty()) { error = if (to.isBlank()) "Add at least one recipient." else "Check this address: ${bad.first()}"; return }
        sending = true; error = null
        scope.launch {
            val html = "<div>" + editor.html() + "</div>"
            val out = try {
                withContext(Dispatchers.IO) { files.map { f -> OutAttachment(f.name, f.mime, ctx.contentResolver.openInputStream(f.uri)!!.use { it.readBytes() }) } }
            } catch (e: Exception) { sending = false; error = "Couldn't read an attachment. Remove it and attach it again."; return@launch }
            val e = Mail.send(a, to, if (showCc) cc else "", subject, TextUtil.htmlToText(html), draft.inReplyTo, draft.references, html, out)
            sending = false
            if (e == null) {
                android.widget.Toast.makeText(ctx, "Sent", android.widget.Toast.LENGTH_SHORT).show()
                onClose()
            } else error = e
        }
    }

    ScrollPage(
        "Compose", onClose, backIcon = Icons.Outlined.Close, backLabel = "Discard",
        actions = { SolidButton(if (sending) "Sending…" else "Send", enabled = !sending && from != null) { send() } },
    ) {
        if (accounts.size > 1) {
            Eyebrow("From")
            Wrap { accounts.forEach { a -> ChoiceChip(a.id == fromId, "${a.tag} · ${a.email}") { fromId = a.id } } }
        } else if (from != null) Small("From ${from.email}")
        Field(to, { to = it }, "To", KeyboardType.Email, trailing = { if (!showCc) TextAction("Cc") { showCc = true } })
        if (showCc) Field(cc, { cc = it }, "Cc", KeyboardType.Email)
        Field(subject, { subject = it }, "Subject", KeyboardType.Text, capitalize = true)
        // The toolbar and the text are one box.
        Column(Modifier.fillMaxWidth().panel(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            EditorToolbar(editor)
            Hairline()
            RichEditor(editor, initialHtml, Modifier.fillMaxWidth().height(340.dp))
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
        LineButton("Attach files", icon = Icons.Outlined.AttachFile) { picker.launch("*/*") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, type: KeyboardType,
    capitalize: Boolean = false, trailing: (@Composable () -> Unit)? = null,
    visual: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    supporting: String? = null,
) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        shape = MaterialTheme.shapes.small, trailingIcon = trailing, visualTransformation = visual,
        supportingText = supporting?.let { s -> { Text(s) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = type, autoCorrectEnabled = false,
            capitalization = if (capitalize) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
        ),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}
