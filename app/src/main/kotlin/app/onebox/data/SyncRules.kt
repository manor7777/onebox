package app.onebox.data

import java.util.concurrent.ConcurrentHashMap

/**
 * When the push connection must re-read the inbox after IMAP IDLE returns. Plain JVM code (testable off-device).
 *
 * IDLE returns for two reasons: the server reported something (new mail, a flag changed, a message expunged), or the
 * keep-alive NOOP ended it. Only the first needs a full resync (60 envelopes, snippets, Spam, prefetch); a keep-alive
 * wake that brought no news costs nothing more. A full sync still runs at least every [MAX_QUIET_MS] as a safety net,
 * in case a server changed something without telling us.
 */
object IdleWake {
    const val MAX_QUIET_MS = 60 * 60_000L

    /**
     * @param keepAlive the wake was caused by our own keep-alive NOOP (or a poll), not by the server.
     * @param countBefore / [countAfter] the folder's message count before and after the wait.
     * @param eventsSeen a message-count or message-changed event arrived since the last sync.
     * @param lastSyncAt / [now] when the last full sync ran, and the time now (ms).
     */
    fun needsSync(keepAlive: Boolean, countBefore: Int, countAfter: Int, eventsSeen: Boolean, lastSyncAt: Long, now: Long): Boolean =
        !keepAlive || eventsSeen || countBefore != countAfter || now - lastSyncAt >= MAX_QUIET_MS
}

/**
 * Remembers downloads that failed (a body that won't fetch or parse), so they aren't tried again on every wake-up.
 * A failed key is skipped for [retryAfterMs], then tried once more. In memory only: a restart tries everything again.
 * Keys are kept per account (`accountId` + message key). Thread-safe.
 */
class RetryGate(private val retryAfterMs: Long = 60 * 60_000L) {
    private val failedAt = ConcurrentHashMap<String, Long>()

    private fun k(accountId: String, key: String) = "$accountId\u0002$key"

    fun shouldTry(accountId: String, key: String, now: Long = System.currentTimeMillis()): Boolean {
        val t = failedAt[k(accountId, key)] ?: return true
        return now - t >= retryAfterMs
    }

    fun failed(accountId: String, key: String, now: Long = System.currentTimeMillis()) { failedAt[k(accountId, key)] = now }

    fun succeeded(accountId: String, key: String) { failedAt.remove(k(accountId, key)) }

    fun forgetAccount(accountId: String) { failedAt.keys.removeIf { it.startsWith("$accountId\u0002") } }

    fun size() = failedAt.size
}
