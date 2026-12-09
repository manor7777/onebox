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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.TextUtil
import app.onebox.mail.Mail
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.launch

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
    var body by remember { mutableStateOf(draft.body) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val from = accounts.firstOrNull { it.id == fromId }

    fun send() {
        val a = from ?: return
        val bad = to.split(',').map { it.trim() }.filter { it.isNotEmpty() }.filterNot { TextUtil.looksLikeEmail(it.substringAfter('<').removeSuffix(">")) }
        if (to.isBlank() || bad.isNotEmpty()) { error = if (to.isBlank()) "Add at least one recipient." else "Check this address: ${bad.first()}"; return }
        sending = true; error = null
        scope.launch {
            val e = Mail.send(a, to, if (showCc) cc else "", subject, body, draft.inReplyTo)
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
                OutlinedTextField(
                    body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 260.dp),
                    placeholder = { Text("Write your message") }, shape = RoundedCornerShape(20.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = fieldColors(),
                )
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
