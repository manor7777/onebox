package app.onebox

import android.app.Application
import app.onebox.mail.Mail
import app.onebox.push.Notifier
import app.onebox.push.Push
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

class OneboxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Local-only crash capture (as in Firsthand): the next launch shows the trace. Nothing leaves the device.
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                File(filesDir, "crash.txt").writeText("Onebox ${BuildInfo.version(this)}\nThread: ${t.name}\n$sw")
            }
            prev?.uncaughtException(t, e)
        }
        // Setup failures here must not stop the crash screen from showing.
        runCatching {
            Mail.init(this)
            Notifier.channels(this)
            Push.ensure(this)
        }.onFailure { e ->
            val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
            File(filesDir, "crash.txt").writeText("Onebox ${BuildInfo.version(this)} (startup)\n$sw")
        }
    }
}

object BuildInfo {
    fun version(ctx: android.content.Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
}
