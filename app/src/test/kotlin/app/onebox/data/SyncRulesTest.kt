package app.onebox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRulesTest {
    private val t0 = 1_000_000_000L

    @Test fun keepAliveWakeWithNoNewsSkipsTheSync() {
        assertFalse(IdleWake.needsSync(keepAlive = true, countBefore = 60, countAfter = 60, eventsSeen = false, lastSyncAt = t0, now = t0 + 9 * 60_000L))
    }

    @Test fun anythingTheServerReportedSyncs() {
        // The server ended IDLE itself.
        assertTrue(IdleWake.needsSync(keepAlive = false, countBefore = 60, countAfter = 60, eventsSeen = false, lastSyncAt = t0, now = t0 + 1))
        // New mail or an expunge in the NOOP's answer.
        assertTrue(IdleWake.needsSync(keepAlive = true, countBefore = 60, countAfter = 61, eventsSeen = false, lastSyncAt = t0, now = t0 + 1))
        assertTrue(IdleWake.needsSync(keepAlive = true, countBefore = 60, countAfter = 59, eventsSeen = false, lastSyncAt = t0, now = t0 + 1))
        // A flag changed (read on another device).
        assertTrue(IdleWake.needsSync(keepAlive = true, countBefore = 60, countAfter = 60, eventsSeen = true, lastSyncAt = t0, now = t0 + 1))
    }

    @Test fun aFullSyncStillRunsHourly() {
        assertFalse(IdleWake.needsSync(true, 5, 5, false, lastSyncAt = t0, now = t0 + IdleWake.MAX_QUIET_MS - 1))
        assertTrue(IdleWake.needsSync(true, 5, 5, false, lastSyncAt = t0, now = t0 + IdleWake.MAX_QUIET_MS))
    }

    @Test fun failedBodiesWaitBeforeARetry() {
        val g = RetryGate(retryAfterMs = 60_000L)
        assertTrue(g.shouldTry("a", "k1", now = t0))
        g.failed("a", "k1", now = t0)
        assertFalse(g.shouldTry("a", "k1", now = t0 + 59_999L))
        assertTrue(g.shouldTry("a", "k1", now = t0 + 60_000L))
        // Per account: the same key on another account is unaffected.
        assertTrue(g.shouldTry("b", "k1", now = t0 + 1))
        g.succeeded("a", "k1")
        assertTrue(g.shouldTry("a", "k1", now = t0 + 1))
    }

    @Test fun forgettingAnAccountClearsOnlyItsFailures() {
        val g = RetryGate()
        g.failed("a", "k1", t0); g.failed("a", "k2", t0); g.failed("ab", "k1", t0)
        g.forgetAccount("a")
        assertEquals(1, g.size())
        assertTrue(g.shouldTry("a", "k1", t0 + 1))
        assertFalse(g.shouldTry("ab", "k1", t0 + 1))
    }

    @Test fun serversThatFileSentMailThemselvesGetNoSecondCopy() {
        fun acct(imap: String) = Account(id = "1", email = "x@y.z", imapHost = imap, smtpHost = "s")
        assertTrue(acct("imap.gmail.com").serverSavesSent)
        assertTrue(acct("outlook.office365.com").serverSavesSent) // Outlook.com and Microsoft 365
        assertTrue(acct("Outlook.Office365.com").serverSavesSent)
        assertFalse(acct("imap.mail.me.com").serverSavesSent)
        assertFalse(acct("imap.fastmail.com").serverSavesSent)
        assertFalse(acct("mail.example.org").serverSavesSent)
    }
}
