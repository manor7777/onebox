package app.onebox.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatClear
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.StrikethroughS
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.onebox.data.TextUtil
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

/** Holds the editor's WebView so the toolbar can drive it and Send can read what was written. */
class EditorState {
    internal var web: WebView? = null

    private fun js(code: String) { web?.apply { requestFocus(); evaluateJavascript(code, null) } }

    fun command(cmd: String, arg: String? = null) =
        js("document.execCommand('$cmd', false, ${if (arg == null) "null" else Json.encodeToString(String.serializer(), arg)});")

    /** Only web and mail links: nothing that runs script or opens a local file. */
    fun link(url: String) {
        val u = url.trim()
        if (u.isEmpty()) return command("unlink")
        val full = if (Regex("^(https?://|mailto:)", RegexOption.IGNORE_CASE).containsMatchIn(u)) u else if ('@' in u && ' ' !in u) "mailto:$u" else "https://$u"
        command("createLink", full)
    }

    /** What has been written, as HTML. */
    suspend fun html(): String = suspendCancellableCoroutine { cont ->
        val w = web
        if (w == null) { cont.resume(""); return@suspendCancellableCoroutine }
        w.evaluateJavascript("document.getElementById('e').innerHTML") { r ->
            cont.resume(runCatching { Json.decodeFromString(String.serializer(), r) }.getOrDefault(""))
        }
    }
}

/** A small rich-text editor (a contenteditable page; JavaScript is on, but the page can't load anything from the web). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RichEditor(state: EditorState, initialHtml: String, modifier: Modifier = Modifier) {
    val dark = isDarkGlass()
    val textColor = String.format("#%06X", MaterialTheme.colorScheme.onSurface.toArgb() and 0xFFFFFF)
    val pane = if (dark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.07f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.62f)
    AndroidView(
        modifier = modifier.clip(RoundedCornerShape(20.dp)).background(pane),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                setBackgroundColor(0)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                }
                val page = "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                    "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:\">" +
                    "<style>html,body{margin:0;background:transparent}body{padding:14px;font:16px/1.45 sans-serif;color:$textColor;word-wrap:break-word}" +
                    "#e{min-height:280px;outline:none}a{color:#4a8cf7}ul,ol{margin:4px 0;padding-left:24px}</style></head>" +
                    "<body><div id=\"e\" contenteditable=\"true\">$initialHtml</div></body></html>"
                loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
                state.web = this
            }
        },
        onRelease = { if (state.web === it) state.web = null },
    )
}

/** Bold, italic, underline, strikethrough, lists, link and clear formatting. */
@Composable
fun EditorToolbar(state: EditorState) {
    var linkDialog by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable fun b(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) =
            IconButton(onClick) { Icon(icon, label) }
        b(Icons.Outlined.FormatBold, "Bold") { state.command("bold") }
        b(Icons.Outlined.FormatItalic, "Italic") { state.command("italic") }
        b(Icons.Outlined.FormatUnderlined, "Underline") { state.command("underline") }
        b(Icons.Outlined.StrikethroughS, "Strikethrough") { state.command("strikeThrough") }
        b(Icons.Outlined.FormatListBulleted, "Bullet list") { state.command("insertUnorderedList") }
        b(Icons.Outlined.FormatListNumbered, "Numbered list") { state.command("insertOrderedList") }
        b(Icons.Outlined.Link, "Link") { linkDialog = true }
        b(Icons.Outlined.FormatClear, "Clear formatting") { state.command("removeFormat") }
    }
    if (linkDialog) {
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { linkDialog = false },
            title = { Text("Add a link") },
            text = {
                OutlinedTextField(
                    url, { url = it }, singleLine = true, placeholder = { Text("example.com") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri, autoCorrectEnabled = false),
                )
            },
            confirmButton = { TextButton(onClick = { linkDialog = false; state.link(url) }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { linkDialog = false }) { Text("Cancel") } },
        )
    }
}
