package app.onebox.push

import android.util.Log
import app.onebox.data.Account
import app.onebox.data.PushStatus
import app.onebox.mail.Imap
import app.onebox.mail.Mail
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPStore
import javax.mail.AuthenticationFailedException
import javax.mail.Folder

/**
 * One account's push connection: signs in, opens INBOX and waits in IMAP IDLE, so the server tells us about new
 * mail the moment it arrives (no polling). Every wake-up resyncs the inbox and notifies new unread mail.
 *
 * A keep-alive thread interrupts IDLE with a NOOP every [Imap.KEEPALIVE_MS], which re-arms IDLE before the server or
 * a mobile network forgets the connection, and finds a dead socket. Failures reconnect with backoff; a network
 * change [kick]s the connection so it reconnects at once on the new network.
 */
class IdleConnection(val account: Account, private val online: () -> Boolean) {
    @Volatile private var running = true
    @Volatile private var kicked = false
    @Volatile private var sleeping = false
    @Volatile private var store: IMAPStore? = null
    private val thread = Thread(::loop, "idle-${account.id}")

    fun start() = thread.start()

    fun stop() {
        running = false
        closeAsync()
        if (sleeping) thread.interrupt()
    }

    /** Drop the current connection (if any) and reconnect now. */
    fun kick() {
        kicked = true
        closeAsync()
        if (sleeping) thread.interrupt()
    }

    private fun closeAsync() {
        val s = store ?: return
        Thread { runCatching { s.close() } }.start()
    }

    private fun pause(ms: Long) {
        sleeping = true
        try { Thread.sleep(ms) } catch (_: InterruptedException) {} finally { sleeping = false }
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
                Mail.setStatus(account.id, PushStatus.Connecting)
                val s = Imap.connect(account, Mail.password(account), idle = true)
                store = s
                if (!running) break
                // A kick that arrived while connecting found no store to close: honour it now.
                if (kicked) continue
                val inbox = s.getFolder("INBOX") as IMAPFolder
                inbox.open(Folder.READ_ONLY)
                Mail.syncOpenInbox(account, inbox, notify = true)
                if (kicked) continue
                backoff = 5_000L
                if (s.hasCapability("IDLE")) {
                    Mail.setStatus(account.id, PushStatus.Live)
                    keepAlive = Thread({ keepAlive(inbox) }, "keepalive-${account.id}").apply { isDaemon = true; start() }
                    while (running && inbox.isOpen && !kicked) {
                        inbox.idle(true) // returns after the server reports something, or after the keep-alive NOOP
                        if (!running) break
                        Mail.syncOpenInbox(account, inbox, notify = true)
                    }
                } else {
                    Mail.setStatus(account.id, PushStatus.Polling)
                    while (running && inbox.isOpen && !kicked) {
                        pause(2 * 60_000L)
                        if (!running || kicked) break
                        Mail.syncOpenInbox(account, inbox, notify = true)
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
                // Any command ends the IDLE in progress; the push thread re-reads the inbox and idles again.
                inbox.doCommand(IMAPFolder.ProtocolCommand { p -> p.noop(); null })
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            // The connection is dead; closing it makes the push thread reconnect.
            closeAsync()
        }
    }
}
