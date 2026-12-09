package app.onebox.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.onebox.MainActivity
import app.onebox.R
import app.onebox.data.Account
import app.onebox.data.MailItem
import app.onebox.mail.Mail
import kotlinx.coroutines.launch

/** New-mail notifications: one per message (tag = message key), grouped, with Archive and Mark read. */
object Notifier {
    const val CH_MAIL = "mail"
    const val CH_PUSH = "push"
    const val PUSH_ID = 1
    private const val MAIL_ID = 2
    private const val SUMMARY_TAG = "summary"
    private const val GROUP = "onebox.mail"
    const val EXTRA_KEY = "open_key"

    fun manager(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    fun channels(ctx: Context) {
        val nm = manager(ctx)
        nm.createNotificationChannel(NotificationChannel(CH_MAIL, "New mail", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "A notification for each new email in your inbox"
        })
        nm.createNotificationChannel(NotificationChannel(CH_PUSH, "Push service", NotificationManager.IMPORTANCE_MIN).apply {
            description = "The quiet notification Android requires while Onebox keeps its push connection open. You can turn this one off."
            setShowBadge(false)
        })
    }

    private fun allowed(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun newMail(a: Account, items: List<MailItem>) {
        val ctx = Mail.app
        if (items.isEmpty() || !allowed(ctx)) return
        val nm = manager(ctx)
        for (m in items.sortedBy { it.date }) {
            val open = PendingIntent.getActivity(
                ctx, m.key.hashCode(),
                Intent(ctx, MainActivity::class.java).putExtra(EXTRA_KEY, m.key).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = m.snippet?.takeIf { it.isNotBlank() }
            val n = NotificationCompat.Builder(ctx, CH_MAIL)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(a.color.toInt())
                .setContentTitle(m.fromName)
                .setContentText(m.subject)
                .setStyle(NotificationCompat.BigTextStyle().bigText(if (text != null) "${m.subject}\n$text" else m.subject))
                .setSubText(if (a.nickname.isBlank()) a.email else "${a.nickname} · ${a.email}")
                .setWhen(m.date)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .setGroup(GROUP)
                .setAutoCancel(true)
                .setContentIntent(open)
                .addAction(0, "Archive", action(ctx, NotificationActions.ARCHIVE, m.key))
                .addAction(0, "Mark read", action(ctx, NotificationActions.READ, m.key))
                .build()
            nm.notify(m.key, MAIL_ID, n)
        }
        val summary = NotificationCompat.Builder(ctx, CH_MAIL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("New mail")
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .build()
        nm.notify(SUMMARY_TAG, MAIL_ID, summary)
    }

    private fun action(ctx: Context, what: String, key: String) = PendingIntent.getBroadcast(
        ctx, (what + key).hashCode(),
        Intent(ctx, NotificationActions::class.java).setAction(what).putExtra(EXTRA_KEY, key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun cancel(key: String) {
        if (!Mail.isReady()) return
        val nm = manager(Mail.app)
        nm.cancel(key, MAIL_ID)
        tidySummary(nm)
    }

    /** Removes notifications of an account's mail that has since been read or removed elsewhere. */
    fun dropStale(accountId: String, current: List<MailItem>) {
        val nm = manager(Mail.app)
        val unread = current.filter { !it.seen }.map { it.key }.toSet()
        nm.activeNotifications.filter { it.id == MAIL_ID && it.tag != SUMMARY_TAG && it.tag?.startsWith("$accountId\u0001INBOX\u0001") == true && it.tag !in unread }
            .forEach { nm.cancel(it.tag, MAIL_ID) }
        tidySummary(nm)
    }

    fun cancelAccount(accountId: String) {
        val nm = manager(Mail.app)
        nm.activeNotifications.filter { it.id == MAIL_ID && it.tag?.startsWith("$accountId\u0001") == true }.forEach { nm.cancel(it.tag, MAIL_ID) }
        tidySummary(nm)
    }

    private fun tidySummary(nm: NotificationManager) {
        if (nm.activeNotifications.none { it.id == MAIL_ID && it.tag != SUMMARY_TAG }) nm.cancel(SUMMARY_TAG, MAIL_ID)
    }
}

class NotificationActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Mail.init(context)
        val key = intent.getStringExtra(Notifier.EXTRA_KEY) ?: return
        Notifier.cancel(key)
        val pending = goAsync()
        Mail.scope.launch {
            try {
                val item = Mail.byKey(key) ?: return@launch
                when (intent.action) {
                    ARCHIVE -> Mail.archive(item)
                    READ -> Mail.setSeen(item, true)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ARCHIVE = "app.onebox.ARCHIVE"
        const val READ = "app.onebox.READ"
    }
}
