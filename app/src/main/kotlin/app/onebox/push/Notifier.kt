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
import app.onebox.data.Reply
import app.onebox.data.TextUtil
import app.onebox.mail.Mail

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
    /** Proves an intent came from one of our own notifications (MainActivity is exported, for mailto: links). */
    const val EXTRA_TOKEN = "open_token"

    /** Makes each message's intents distinct, so two messages can never share (and overwrite) one PendingIntent. */
    private fun forKey(key: String) = android.net.Uri.Builder().scheme("onebox").authority("message").appendQueryParameter("k", key).build()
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
        val loud = items.filter { it.fromAddr.trim().lowercase() !in Mail.prefs.quietSenders.value }
        if (loud.isEmpty() || !allowed(ctx)) return
        val nm = manager(ctx)
        val acct = if (a.nickname.isBlank()) a.email else "${a.nickname} · ${a.email}"
        for (m in loud.sortedBy { it.date }) {
            val open = PendingIntent.getActivity(
                ctx, m.key.hashCode(),
                Intent(ctx, MainActivity::class.java).setData(forKey(m.key)).putExtra(EXTRA_KEY, m.key).putExtra(EXTRA_TOKEN, Mail.prefs.launchToken)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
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
            val code = app.onebox.data.Codes.find(m.subject, Mail.bodies.get(a.id, m.key)?.plain ?: m.snippet.orEmpty())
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
                .apply { if (code != null) addAction(copyAction(ctx, m.key, code)) }
                .addAction(NotificationCompat.Action.Builder(0, "Mark as read", action(ctx, NotificationActions.READ, m.key))
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build())
                .addAction(NotificationCompat.Action.Builder(0, "Archive", action(ctx, NotificationActions.ARCHIVE, m.key))
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_ARCHIVE).setShowsUserInterface(false).build())
                // Android shows three buttons at most, and nobody answers a login code.
                .apply { if (code == null) addAction(reply) }
                .build()
            nm.notify(m.key, MAIL_ID, n)
        }
        postSummary(nm)
    }

    /** The message notifications the posted summary lists, so it is only re-posted when they change. */
    @Volatile private var summarised: Set<String> = emptySet()

    private fun children(nm: NotificationManager) = nm.activeNotifications.filter { it.id == MAIL_ID && it.tag != SUMMARY_TAG }

    /** "3 new messages", listing sender and subject of each, like Gmail's bundle. */
    private fun postSummary(nm: NotificationManager, kids: List<android.service.notification.StatusBarNotification> = children(nm)) {
        val ctx = Mail.app
        if (kids.isEmpty()) { nm.cancel(SUMMARY_TAG, MAIL_ID); summarised = emptySet(); return }
        summarised = kids.mapNotNull { it.tag }.toSet()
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
        Intent(ctx, NotificationActions::class.java).setAction(NotificationActions.REPLY).setData(forKey(key)).putExtra(EXTRA_KEY, key),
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
                Intent(ctx, MainActivity::class.java).setData(forKey(item.key)).putExtra(EXTRA_KEY, item.key).putExtra(EXTRA_TOKEN, Mail.prefs.launchToken),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        manager(ctx).notify("replyfail" + item.key, MAIL_ID + 1, n)
    }

    private fun action(ctx: Context, what: String, key: String) = PendingIntent.getBroadcast(
        ctx, (what + key).hashCode(),
        Intent(ctx, NotificationActions::class.java).setAction(what).setData(forKey(key)).putExtra(EXTRA_KEY, key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** "Copy 482913" for a login code. On the lock screen it asks to unlock first. */
    private fun copyAction(ctx: Context, key: String, code: String) = NotificationCompat.Action.Builder(
        0, "Copy $code",
        PendingIntent.getBroadcast(
            ctx, (NotificationActions.COPY + key).hashCode(),
            Intent(ctx, NotificationActions::class.java).setAction(NotificationActions.COPY).setData(forKey(key)).putExtra(EXTRA_KEY, key).putExtra(NotificationActions.EXTRA_CODE, code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).setShowsUserInterface(false).setAuthenticationRequired(true).build()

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
        val stale = nm.activeNotifications.filter { it.id == MAIL_ID && it.tag != SUMMARY_TAG && it.tag?.startsWith("$accountId\u0001INBOX\u0001") == true && it.tag !in unread }
        stale.forEach { nm.cancel(it.tag, MAIL_ID) }
        // Runs after every sync: leave the summary alone unless a notification actually went.
        if (stale.isNotEmpty()) tidySummary(nm)
    }

    fun cancelAccount(accountId: String) {
        val nm = manager(Mail.app)
        nm.activeNotifications.filter { it.id == MAIL_ID && it.tag?.startsWith("$accountId\u0001") == true }.forEach { nm.cancel(it.tag, MAIL_ID) }
        tidySummary(nm)
    }

    /** Removes the summary when no message notifications are left, and re-posts it only if the ones it lists changed. */
    private fun tidySummary(nm: NotificationManager) {
        val active = nm.activeNotifications
        val kids = active.filter { it.id == MAIL_ID && it.tag != SUMMARY_TAG }
        if (kids.isEmpty()) { nm.cancel(SUMMARY_TAG, MAIL_ID); summarised = emptySet(); return }
        if (active.none { it.id == MAIL_ID && it.tag == SUMMARY_TAG }) return
        if (kids.mapNotNull { it.tag }.toSet() != summarised) postSummary(nm, kids)
    }
}

class NotificationActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Mail.init(context)
        val key = intent.getStringExtra(Notifier.EXTRA_KEY) ?: return
        if (intent.action == REPLY) {
            val text = androidx.core.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notifier.KEY_REPLY)?.toString()?.trim()
            if (text.isNullOrEmpty()) { Notifier.cancel(key); return }
            // Sending can take a while (look the message up, SMTP, save to Sent), longer than a broadcast may run: hand it to WorkManager.
            val req = androidx.work.OneTimeWorkRequestBuilder<ReplyWorker>()
                .setInputData(androidx.work.workDataOf("key" to key, "text" to text))
                .setConstraints(online)
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            androidx.work.WorkManager.getInstance(context).enqueue(req)
            return
        }
        if (intent.action == COPY) {
            val code = intent.getStringExtra(EXTRA_CODE) ?: return
            val clip = android.content.ClipData.newPlainText("Login code", code)
            // Android then hides it in its clipboard preview.
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
            // Android 13 and later say so themselves.
            if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(context, "Code copied", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        Notifier.cancel(key)
        // Only queued here. Mail work must never run inside the broadcast, not even with goAsync(): Android shows "isn't responding" if
        // a broadcast takes more than about 10 seconds, and on a bad connection signing in alone can take longer.
        when (intent.action) {
            ARCHIVE -> Mail.fromNotification(key, app.onebox.data.MailOp.Archive)
            READ -> Mail.fromNotification(key, app.onebox.data.MailOp.Read)
        }
    }

    companion object {
        const val ARCHIVE = "app.onebox.ARCHIVE"
        const val READ = "app.onebox.READ"
        const val REPLY = "app.onebox.REPLY"
        const val COPY = "app.onebox.COPY"
        const val EXTRA_CODE = "code"
    }
}

private val online = androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build()

/**
 * Tells the servers about queued actions (archive, read, star...) once there is a connection, also if the app was closed
 * meanwhile, and keeps trying while a server can't be reached.
 */
class ActionWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Mail.init(applicationContext)
        return if (Mail.carryOut()) Result.success() else Result.retry()
    }

    companion object {
        /** One worker for the whole queue; asking again starts its waiting over. */
        fun schedule(ctx: Context, delayMs: Long) {
            val req = androidx.work.OneTimeWorkRequestBuilder<ActionWorker>().setConstraints(online).apply {
                // Android doesn't allow both.
                if (delayMs > 0) setInitialDelay(delayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                else setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }.build()
            runCatching { androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork("actions", androidx.work.ExistingWorkPolicy.REPLACE, req) }
        }
    }
}

/** Sends a reply typed into a notification. Runs as (expedited) background work so it survives the broadcast that started it. */
class ReplyWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        Mail.init(applicationContext)
        val key = inputData.getString("key") ?: return Result.failure()
        val replyText = inputData.getString("text") ?: return Result.failure()
        try {
            val item = Mail.byKey(key) ?: return Result.failure()
            val a = Mail.account(item.accountId) ?: return Result.failure()
            // Quote the original like a normal reply (reading it also marks it read).
            val body = runCatching { Mail.open(item) }.getOrNull()
            val original = body?.plain ?: item.snippet.orEmpty()
            val text = replyText + "\n\nOn ${TextUtil.fullDate(item.date)}, ${item.fromName} <${item.fromAddr}> wrote:\n" + TextUtil.quote(original)
            val err = Mail.send(a, Reply.recipient(item), "", TextUtil.replySubject(item.subject), text, item.messageId, Reply.references(body?.references, item.messageId))
            if (err != null) Notifier.replyFailed(item, err) else Mail.setSeen(item, true)
        } finally {
            // The reply notification shows a spinner until it is updated or removed.
            Notifier.cancel(key)
        }
        return Result.success()
    }
}
