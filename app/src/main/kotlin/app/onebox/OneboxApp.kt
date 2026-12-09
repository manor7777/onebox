package app.onebox

import android.app.Application
import app.onebox.mail.Mail
import app.onebox.push.Notifier
import app.onebox.push.Push

class OneboxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Mail.init(this)
        Notifier.channels(this)
        Push.ensure(this)
    }
}
