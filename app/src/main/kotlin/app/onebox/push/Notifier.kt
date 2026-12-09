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
import app.onebox.data.TextUtil
import app.onebox.mail.Mail
import kotlinx.coroutines.launch

/** New-mail notifications: one per message (tag = message key), grouped, with Archive and Mark read. */
object Notifier {
    /** "mail_alerts", not the first build's "mail": a channel's importance can't be raised once created, so the new one
     *  starts out as a high-priority alert (sound, vibration, heads-up pop-up) even where the old one was turned down. */
    const val CH_MAIL = "mail_alerts"
    const val CH_PUSH = "push"
    const val PUSH_ID = 1
    private const val MAIL_ID = 2
    private const val SUMMARY_TAG = "summary"
    private const val GROUP = "onebox.mail"
    const val EXTRA_KEY = "open_key"
    const val KEY_REPLY = "reply_text"

    fun manager(ctx: Context): NotificationManager = ctx.getSystemService(NotificationManager::class.java)

    fun channels(ctx: Context) {
        val nm = manager(ctx)
        nm.deleteNotificationChannel("mail")
        nm.createNotificationChannel(NotificationChannel(CH_MAIL, "New mail", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "A pop-up alert with sound for each new email in your inbox, also while Onebox is open"
            enableVibration(true)
            enableLights(true)
            setShowBadge(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        })
        nm.createNotificationChannel(NotificationChannel(CH_PUSH, "Push service", NotificationManager.IMPORTANCE_MIN).apply {
            description = "The quiet notification Android requires while Onebox keeps its push connection open. You can turn this one off."
            setShowBadge(false)
        })
    }

    private fun allowed(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * Gmail-style: the sender's initial as the picture, sender as title, subject (bold) and preview, expandable to the
     * whole preview; Mark as read, Archive and an inline Reply. Several new mails collapse into a summary listing them.
     * On the lock screen only "New email" and the account show until the phone is unlocked.
     */
    fun newMail(a: Account, items: List<MailItem>) {
        val ctx = Mail.app
        if (items.isEmpty() || !allowed(ctx)) return
        val nm = manager(ctx)
        val acct = if (a.nickname.isBlank()) a.email else "${a.nickname} · ${a.email}"
        for (m in items.sortedBy { it.date }) {
            val open = PendingIntent.getActivity(
                ctx, m.key.hashCode(),
                Intent(ctx, MainActivity::class.java).putExtra(EXTRA_KEY, m.key).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val preview = m.snippet?.takeIf { it.isNotBlank() }
            val subject = android.text.SpannableString(m.subject).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
            }
            val collapsed: CharSequence = if (preview != null) android.text.SpannableStringBuilder(subject).append(" — ").append(preview) else subject
            val expanded: CharSequence = if (preview != null) android.text.SpannableStringBuilder(subject).append("\n").append(preview) else subject
            val reply = NotificationCompat.Action.Builder(0, "Reply", replyIntent(ctx, m.key))
                .addRemoteInput(androidx.core.app.RemoteInput.Builder(KEY_REPLY).setLabel("Reply to ${m.fromName}").build())
                .setAllowGeneratedReplies(false)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .build()
            val public = NotificationCompat.Builder(ctx, CH_MAIL)
                .setSmallIcon(R.drawable.ic_notify).setColor(a.color.toInt())
                .setContentTitle("New email").setSubText(acct).build()
            val n = NotificationCompat.Builder(ctx, CH_MAIL)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(a.color.toInt())
                .setLargeIcon(avatar(m.fromName, m.fromAddr))
                .setContentTitle(m.fromName)
                .setContentText(collapsed)
                .setStyle(NotificationCompat.BigTextStyle().bigText(expanded).setSummaryText(acct))
                .setSubText(acct)
                .setWhen(m.date)
                .setShowWhen(true)
                .setCategory(NotificationCompat.CATEGORY_EMAIL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setGroup(GROUP)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(NotificationCompat.Action.Builder(0, "Mark as read", action(ctx, NotificationActions.READ, m.key))
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build())
                .addAction(NotificationCompat.Action.Builder(0, "Archive", action(ctx, NotificationActions.ARCHIVE, m.key))
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_ARCHIVE).setShowsUserInterface(false).build())
                .addAction(reply)
                .build()
            nm.notify(m.key, MAIL_ID, n)
        }
        postSummary(nm)
    }

    /** "3 new messages", listing sender and subject of each, like Gmail's bundle. */
    private fun postSummary(nm: NotificationManager) {
        val ctx = Mail.app
        val kids = nm.activeNotifications.filter { it.id == MAIL_ID && it.tag != SUMMARY_TAG }
        if (kids.isEmpty()) { nm.cancel(SUMMARY_TAG, MAIL_ID); return }
        val style = NotificationCompat.InboxStyle()
        kids.sortedByDescending { it.notification.`when` }.take(6).forEach { sbn ->
            val who = sbn.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE) ?: ""
            val what = sbn.notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT) ?: ""
            style.addLine(android.text.SpannableStringBuilder(who).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
            }.append("  ").append(what))
        }
        if (kids.size > 6) style.setSummaryText("+${kids.size - 6} more")
        val title = if (kids.size == 1) "1 new message" else "${kids.size} new messages"
        val summary = NotificationCompat.Builder(ctx, CH_MAIL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setStyle(style.setBigContentTitle(title))
            .setNumber(kids.size)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        nm.notify(SUMMARY_TAG, MAIL_ID, summary)
    }

    /** The sender's initial on their colour (the same colours as the inbox avatars). */
    private fun avatar(name: String, addr: String): android.graphics.Bitmap {
        val size = 128
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val key = addr.ifBlank { name }.lowercase()
        val hue = ((key.hashCode() and 0x7fffffff) % 360).toFloat()
        val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hue, 0.45f, 0.52f)) }
        c.drawCircle(size / 2f, size / 2f, size / 2f, bg)
        val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = size * 0.46f; textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        val y = size / 2f - (tp.descent() + tp.ascent()) / 2f
        c.drawText(app.onebox.data.TextUtil.initial(name), size / 2f, y, tp)
        return bmp
    }

    private fun replyIntent(ctx: Context, key: String) = PendingIntent.getBroadcast(
        ctx, ("reply" + key).hashCode(),
        Intent(ctx, NotificationActions::class.java).setAction(NotificationActions.REPLY).putExtra(EXTRA_KEY, key),
        // Mutable so Android can add the typed reply to it (explicit intent, so this is safe).
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Shown if a reply sent from a notification fails. */
    fun replyFailed(item: MailItem, message: String) {
        val ctx = Mail.app
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CH_MAIL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Reply to ${item.fromName} not sent")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, item.key.hashCode(),
                Intent(ctx, MainActivity::class.java).putExtra(EXTRA_KEY, item.key), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        manager(ctx).notify("replyfail" + item.key, MAIL_ID + 1, n)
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
        else if (nm.activeNotifications.any { it.tag == SUMMARY_TAG }) postSummary(nm)
    }
}

class NotificationActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Mail.init(context)
        val key = intent.getStringExtra(Notifier.EXTRA_KEY) ?: return
        val replyText = if (intent.action == REPLY)
            androidx.core.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifier.KEY_REPLY)?.toString()?.trim()
        else null
        if (intent.action != REPLY) Notifier.cancel(key)
        val pending = goAsync()
        Mail.scope.launch {
            try {
                val item = Mail.byKey(key) ?: return@launch
                when (intent.action) {
                    ARCHIVE -> Mail.archive(item)
                    READ -> Mail.setSeen(item, true)
                    REPLY -> {
                        if (replyText.isNullOrEmpty()) return@launch
                        val a = Mail.account(item.accountId) ?: return@launch
                        // Quote the original like a normal reply (reading it also marks it read).
                        val original = runCatching { Mail.open(item).plain }.getOrDefault(item.snippet.orEmpty())
                        val text = replyText + "\n\nOn ${TextUtil.fullDate(item.date)}, ${item.fromName} <${item.fromAddr}> wrote:\n" + TextUtil.quote(original)
                        val err = Mail.send(a, item.fromAddr, "", TextUtil.replySubject(item.subject), text, item.messageId)
                        if (err != null) Notifier.replyFailed(item, err) else Mail.setSeen(item, true)
                    }
                }
            } finally {
                // A reply's notification shows a spinner until it is updated or removed.
                if (intent.action == REPLY) Notifier.cancel(key)
                pending.finish()
            }
        }
    }

    companion object {
        const val ARCHIVE = "app.onebox.ARCHIVE"
        const val READ = "app.onebox.READ"
        const val REPLY = "app.onebox.REPLY"
    }
}
