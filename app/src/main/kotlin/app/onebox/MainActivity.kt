package app.onebox

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onebox.data.Mailto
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
                setBackgroundColor(android.graphics.Color.WHITE) // the window behind is dark at night, the text isn't light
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
            val accent by Mail.prefs.accent.collectAsStateWithLifecycle()
            val corners by Mail.prefs.corners.collectAsStateWithLifecycle()
            val pending by launch.collectAsStateWithLifecycle()
            OneboxTheme(accent, theme, corners) {
                AppRoot(pending) { launch.value = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        Mail.setVisible(true)
    }

    override fun onStop() {
        Mail.setVisible(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // In the foreground Android always lets us (re)start the push service.
        runCatching { Push.ensure(this) }
    }

    private fun handle(i: Intent?) {
        if (i == null) return
        // Only our own notifications carry the token; another app can't make this exported activity open a message.
        if (i.getStringExtra(Notifier.EXTRA_TOKEN) == Mail.prefs.launchToken) {
            i.getStringExtra(Notifier.EXTRA_KEY)?.let { launch.value = Launch.Open(it); return }
        }
        if (i.action == Intent.ACTION_SENDTO || i.action == Intent.ACTION_VIEW) {
            val uri = i.data ?: return
            if (uri.scheme != "mailto") return
            val d = Mailto.parse(uri.encodedSchemeSpecificPart.orEmpty())
            launch.value = Launch.Compose(to = d.to, cc = d.cc, subject = d.subject, body = d.body)
        }
    }
}
