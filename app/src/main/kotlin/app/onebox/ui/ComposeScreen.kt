package app.onebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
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
    val hz = remember { HazeState() }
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

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GlassHeaderPage(
            hz,
            header = {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(hz, Icons.Outlined.Close, "Discard", onClick = onClose)
                    Text("New message", Modifier.padding(start = 14.dp).weight(1f), style = MaterialTheme.typography.titleLarge)
                    GlassPillButton(hz, Icons.AutoMirrored.Outlined.Send, if (sending) "Sending…" else "Send", enabled = !sending && from != null) { send() }
                }
            },
        ) { headerH ->
            Column(
                Modifier.fillMaxSize().haze(hz).glassBackdrop().verticalScroll(rememberScrollState())
                    .padding(top = headerH + ScrimFade + 6.dp, start = 16.dp, end = 16.dp).imePadding().navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (accounts.size > 1) {
                    Text("From", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        accounts.forEach { a -> GlassChip(hz, a.id == fromId, "${a.tag} · ${a.email}") { fromId = a.id } }
                    }
                } else if (from != null) Text("From ${from.email}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Field(to, { to = it }, "To", KeyboardType.Email, trailing = {
                    if (!showCc) TextButton(onClick = { showCc = true }) { Text("Cc") }
                })
                if (showCc) Field(cc, { cc = it }, "Cc", KeyboardType.Email)
                Field(subject, { subject = it }, "Subject", KeyboardType.Text, capitalize = true)
                EditorToolbar(editor)
                RichEditor(editor, initialHtml, Modifier.fillMaxWidth().height(340.dp))
                files.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)).padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.AttachFile, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sizeText(f.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ files.remove(f) }) { Icon(Icons.Outlined.Close, "Remove ${f.name}") }
                    }
                }
                TextButton(onClick = { picker.launch("*/*") }) {
                    Icon(Icons.Outlined.AttachFile, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Attach files")
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
fun fieldColors(): TextFieldColors {
    // Glass fields: a see-through pane with a faint rim, the accent rim when focused.
    val pane = if (isDarkGlass()) Color.White.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.62f)
    return OutlinedTextFieldDefaults.colors(
        unfocusedContainerColor = pane,
        focusedContainerColor = pane,
        unfocusedBorderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
    )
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
        shape = RoundedCornerShape(20.dp), trailingIcon = trailing, visualTransformation = visual,
        supportingText = supporting?.let { s -> { Text(s) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = type, autoCorrectEnabled = false,
            capitalization = if (capitalize) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
        ),
        colors = fieldColors(),
    )
}
