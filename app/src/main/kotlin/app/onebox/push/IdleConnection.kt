package app.onebox.push

import android.util.Log
import app.onebox.data.Account
import app.onebox.data.IdleWake
import app.onebox.data.PushStatus
import app.onebox.mail.Imap
import app.onebox.mail.Mail
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.mail.AuthenticationFailedException
import kotlin.concurrent.withLock
import javax.mail.Folder
import javax.mail.event.MessageChangedListener
import javax.mail.event.MessageCountAdapter
import javax.mail.event.MessageCountEvent

/**
 * One account's push connection: signs in, opens INBOX and waits in IMAP IDLE, so the server tells us about new
 * mail the moment it arrives (no polling). A wake-up with news resyncs the inbox and notifies new unread mail.
 *
 * A keep-alive thread interrupts IDLE with a NOOP every [Imap.KEEPALIVE_MS], which re-arms IDLE before the server or
 * a mobile network forgets the connection, and finds a dead socket. A keep-alive wake that brought no news (no count
 * change, no message events) skips the resync: see [IdleWake]. Failures reconnect with backoff; a network change
 * [kick]s the connection so it reconnects at once on the new network.
 */
class IdleConnection(val account: Account, private val online: () -> Boolean) {
    @Volatile private var running = true
    @Volatile private var kicked = false
    @Volatile private var store: IMAPStore? = null
    private val thread = Thread(::loop, "idle-${account.id}")

    /** Guards [wakeRequested]; [pause] waits on [woken], [stop] and [kick] signal it. */
    private val lock = ReentrantLock()
    private val woken = lock.newCondition()
    /** Set by [stop]/[kick]: the next (or current) [pause] returns at once. Never lost, whenever it is set. */
    private var wakeRequested = false

    /** Set by the keep-alive just before its NOOP ends IDLE, so the push thread knows the wake was ours. */
    @Volatile private var keepAliveWake = false
    /** Set by the folder's listeners when the server reported new, expunged or changed messages. */
    private val events = java.util.concurrent.atomic.AtomicBoolean(false)

    fun start() = thread.start()

    fun stop() {
        running = false
        closeAsync()
        wake()
    }

    /** Drop the current connection (if any) and reconnect now. */
    fun kick() {
        kicked = true
        closeAsync()
        wake()
    }

    private fun wake() = lock.withLock { wakeRequested = true; woken.signalAll() }

    private fun closeAsync() {
        val s = store ?: return
        Thread { runCatching { s.close() } }.start()
    }

    /**
     * Waits [ms], or less if [stop] or [kick] is called. A wake requested just before the wait starts is not lost (it
     * is a flag, not a thread interrupt), so a kick can never be slept through, even the 30-minute wait after a wrong
     * password. The push thread is never interrupted, so JavaMail I/O on it is never cut short.
     */
    private fun pause(ms: Long) = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(ms)
        try {
            while (running && !wakeRequested && left > 0) left = woken.awaitNanos(left)
        } catch (_: InterruptedException) {
        }
        wakeRequested = false
    }

    /** True if the folder needs a full resync after a wait that started with [countBefore] messages. */
    private fun changed(inbox: IMAPFolder, countBefore: Int, keepAlive: Boolean, lastSyncAt: Long): Boolean {
        // getMessageCount on an open folder is the count the server's EXISTS/EXPUNGE responses keep up to date.
        val countAfter = inbox.messageCount
        return IdleWake.needsSync(keepAlive, countBefore, countAfter, events.getAndSet(false), lastSyncAt, System.currentTimeMillis())
    }

    private fun loop() {
        var backoff = 5_000L
        while (running) {
            if (!online()) {
                Mail.setStatus(account.id, PushStatus.Offline)
                pause(60_000) // a network callback kicks us sooner
                continue
            }
            var keepAlive: Thread? = null
            try {
                kicked = false
                lock.withLock { wakeRequested = false } // a kick from before this attempt is already honoured
                Mail.setStatus(account.id, PushStatus.Connecting)
                val s = Imap.connect(account, Mail.password(account), idle = true)
                store = s
                if (!running) break
                // A kick that arrived while connecting found no store to close: honour it now.
                if (kicked) continue
                val inbox = s.getFolder("INBOX") as IMAPFolder
                // New, expunged or re-flagged messages reported by the server (during IDLE or in a NOOP's answer).
                inbox.addMessageCountListener(object : MessageCountAdapter() {
                    override fun messagesAdded(e: MessageCountEvent) = events.set(true)
                    override fun messagesRemoved(e: MessageCountEvent) = events.set(true)
                })
                inbox.addMessageChangedListener(MessageChangedListener { events.set(true) })
                inbox.open(Folder.READ_ONLY)
                Mail.syncOpenInbox(account, inbox, notify = true)
                var lastSync = System.currentTimeMillis()
                events.set(false)
                if (kicked) continue
                backoff = 5_000L
                if (s.hasCapability("IDLE")) {
                    Mail.setStatus(account.id, PushStatus.Live)
                    keepAlive = Thread({ keepAlive(inbox) }, "keepalive-${account.id}").apply { isDaemon = true; start() }
                    while (running && inbox.isOpen && !kicked) {
                        val count = inbox.messageCount
                        inbox.idle(true) // returns after the server reports something, or after the keep-alive NOOP
                        val ours = keepAliveWake
                        keepAliveWake = false
                        if (!running || kicked) break
                        // A keep-alive wake with no news needs no resync (60 headers, snippets, Spam, prefetch): that
                        // would cost battery every 9 minutes for nothing. Notifications are unaffected: new mail always
                        // changes the count or fires an event, and is then synced and checked against the baseline.
                        if (!changed(inbox, count, ours, lastSync)) continue
                        Mail.syncOpenInbox(account, inbox, notify = true)
                        lastSync = System.currentTimeMillis()
                    }
                } else {
                    Mail.setStatus(account.id, PushStatus.Polling)
                    while (running && inbox.isOpen && !kicked) {
                        val count = inbox.messageCount
                        pause(2 * 60_000L)
                        if (!running || kicked) break
                        // Reading the count sends a NOOP, whose answer brings any news (count, events).
                        if (!changed(inbox, count, keepAlive = true, lastSyncAt = lastSync)) continue
                        Mail.syncOpenInbox(account, inbox, notify = true)
                        lastSync = System.currentTimeMillis()
                    }
                }
            } catch (e: Throwable) {
                if (!running) break
                if (kicked) { kicked = false; pause(1_000); continue }
                Log.w("Onebox", "push ${account.email}: ${e.message}")
                Mail.setStatus(account.id, PushStatus.Error(Imap.friendly(e)))
                // A wrong password won't fix itself: retry rarely.
                pause(if (e is AuthenticationFailedException) 30 * 60_000L else backoff)
                backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
            } finally {
                keepAlive?.interrupt()
                store?.let { s -> runCatching { s.close() } }
                store = null
            }
        }
        Mail.setStatus(account.id, PushStatus.Off)
    }

    private fun keepAlive(inbox: IMAPFolder) {
        try {
            while (running && inbox.isOpen) {
                Thread.sleep(Imap.KEEPALIVE_MS)
                // Any command ends the IDLE in progress; the push thread checks for news and idles again.
                keepAliveWake = true
                inbox.doCommand(IMAPFolder.ProtocolCommand { p -> p.noop(); null })
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            // The connection is dead; closing it makes the push thread reconnect.
            closeAsync()
        }
    }
}
