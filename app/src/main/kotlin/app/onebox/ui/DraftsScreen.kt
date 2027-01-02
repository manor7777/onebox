package app.onebox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.SavedDraft
import app.onebox.data.TextUtil
import app.onebox.mail.Mail

/** Mail you started and didn't send, newest first. Tap one to go on writing. */
@Composable
fun DraftsScreen(onBack: () -> Unit, onOpen: (SavedDraft) -> Unit) {
    val drafts by Mail.drafts.all.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<SavedDraft?>(null) }
    ScrollPage("Drafts", onBack) {
        if (drafts.isEmpty()) Text("No drafts.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Column(Modifier.fillMaxWidth().panel()) {
            drafts.forEachIndexed { i, d ->
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().clickable { onOpen(d) }.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row {
                            Text(d.to.trim().trimEnd(',').ifEmpty { "(no recipient)" }, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Small(TextUtil.listDate(d.updatedAt), Modifier.padding(start = 10.dp))
                        }
                        Text(d.subject.ifBlank { "(no subject)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val text = remember(d.html) { TextUtil.snippet(TextUtil.htmlToText(d.html)) }
                        if (text.isNotEmpty()) Small(text, maxLines = 1)
                    }
                    IconButton({ deleting = d }) { Icon(Icons.Outlined.Close, "Delete draft", Modifier.size(20.dp)) }
                }
            }
        }
        Small("Drafts are kept on this phone only. Those you wrote elsewhere are in each account's own Drafts folder.")
    }
    deleting?.let { d ->
        PlainDialog(
            "Delete this draft?", { deleting = null },
            buttons = { LineButton("Cancel") { deleting = null }; SolidButton("Delete") { Mail.drafts.delete(d.id); deleting = null } },
        ) { Text("What you wrote is deleted from this phone.") }
    }
}

/** "Archived · Undo", for a few seconds after a message was archived or deleted. Sits above the docked bar. */
@Composable
fun UndoBar(modifier: Modifier = Modifier) {
    val offer by Mail.undo.collectAsStateWithLifecycle()
    val o = offer ?: return
    LaunchedEffect(o) { kotlinx.coroutines.delay(Mail.UNDO_MS); Mail.undo.compareAndSet(o, null) }
    Row(
        modifier.navigationBarsPadding().padding(start = Gutter, end = Gutter, bottom = 76.dp).fillMaxWidth().panel(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(o.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextAction("Undo") { Mail.undo.compareAndSet(o, null); o.undo() }
    }
}
