package app.onebox

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.mail.Mail
import app.onebox.push.Notifier
import app.onebox.push.Push
import app.onebox.ui.AppRoot
import app.onebox.ui.Launch
import app.onebox.ui.OneboxTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** What a notification tap or a mailto: link asked to open; the UI consumes it. */
    private val launch = MutableStateFlow<Launch?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // If the previous run crashed, show the trace (selectable) once instead of launching, then clear it.
        val crash = java.io.File(filesDir, "crash.txt")
        if (crash.exists()) {
            val text = crash.readText(); crash.delete()
            setContentView(android.widget.ScrollView(this).apply {
                setPadding(32, 96, 32, 32)
                addView(android.widget.TextView(context).apply {
                    this.text = "Onebox crashed last time. Long-press to copy this and send it over. Relaunch the app to try again.\n\n$text"
                    setTextIsSelectable(true); textSize = 11f
                })
            })
            return
        }
        enableEdgeToEdge()
        Mail.init(this)
        if (savedInstanceState == null) handle(intent)
        setContent {
            val theme by Mail.prefs.theme.collectAsStateWithLifecycle()
            val pending by launch.collectAsStateWithLifecycle()
            OneboxTheme(mode = theme) {
                AppRoot(pending) { launch.value = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        // In the foreground Android always lets us (re)start the push service.
        runCatching { Push.ensure(this) }
    }

    private fun handle(i: Intent?) {
        if (i == null) return
        i.getStringExtra(Notifier.EXTRA_KEY)?.let { launch.value = Launch.Open(it); return }
        if (i.action == Intent.ACTION_SENDTO || i.action == Intent.ACTION_VIEW) {
            val uri = i.data ?: return
            if (uri.scheme != "mailto") return
            val to = uri.schemeSpecificPart.substringBefore('?')
            val q = uri.schemeSpecificPart.substringAfter('?', "")
            val params = q.split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].lowercase() to android.net.Uri.decode(it[1]) } }.toMap()
            launch.value = Launch.Compose(to = android.net.Uri.decode(to), subject = params["subject"].orEmpty(), body = params["body"].orEmpty())
        }
    }
}
