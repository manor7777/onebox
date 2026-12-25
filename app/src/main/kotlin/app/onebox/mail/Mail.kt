package app.onebox.mail

import android.content.Context
import app.onebox.data.Account
import app.onebox.data.Attachment
import app.onebox.data.Baseline
import app.onebox.data.BodyCache
import app.onebox.data.CacheFile
import app.onebox.data.FolderInfo
import app.onebox.data.FolderKind
import app.onebox.data.FolderRef
import app.onebox.data.MailItem
import app.onebox.data.Prefs
import app.onebox.data.PushStatus
import app.onebox.data.RetryGate
import app.onebox.data.Store
import app.onebox.data.TextUtil
import app.onebox.push.Notifier
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import com.sun.mail.imap.IMAPStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.FolderClosedException
import javax.mail.Message
import javax.mail.StoreClosedException

/**
 * Everything the app knows about mail: accounts, the unified inbox (every account's INBOX merged, newest first),
 * folder lists, and the push status of each account. The UI, the push service and notification actions all go
 * through here. Blocking IMAP work runs on [Dispatchers.IO].
 */
object Mail {
    lateinit var app: Context; private set
    lateinit var store: Store; private set
    lateinit var prefs: Prefs; private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val accounts = MutableStateFlow<List<Account>>(emptyList())
    private val inboxes = MutableStateFlow<Map<String, List<MailItem>>>(emptyMap())
    /** The unified inbox. */
    val inbox: StateFlow<List<MailItem>> = inboxes.map { m -> m.values.flatten().sortedByDescending { it.date } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    val folders = MutableStateFlow<Map<String, List<FolderInfo>>>(emptyMap())
    /** Other folders, loaded when opened from the drawer. Key: [FolderRef.key]. */
    val folderLists = MutableStateFlow<Map<String, List<MailItem>>>(emptyMap())
    val status = MutableStateFlow<Map<String, PushStatus>>(emptyMap())
    val refreshing = MutableStateFlow(false)
    val loadingFolder = MutableStateFlow<String?>(null)
    /** One-off messages for the user (shown as a toast). */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private val baselines = ConcurrentHashMap<String, Baseline>()
    private val syncLocks = ConcurrentHashMap<String, Any>()
    private val uiStores = ConcurrentHashMap<String, IMAPStore>()
    private val uiLocks = ConcurrentHashMap<String, Any>()
    private val uiLastUse = ConcurrentHashMap<String, Long>()

    /** True while the app is on screen. Background work that only the open UI needs (the Spam list) waits for it. */
    @Volatile private var uiVisible = false
    fun setVisible(v: Boolean) { uiVisible = v; if (v && ::app.isInitialized) syncSpamQuietly() }

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        store = Store(app)
        prefs = Prefs(app)
        accounts.value = store.accounts()
        val c = store.loadCache()
        val ids = accounts.value.map { it.id }.toSet()
        inboxes.value = c.inbox.filterKeys { it in ids }
        folders.value = c.folders.filterKeys { it in ids }
        folderLists.value = c.lists.filterKeys { k -> k.substringBefore('\u0001') in ids || k.startsWith(FolderRef.UNIFIED) }
        bodies = BodyCache(java.io.File(app.cacheDir, "bodies"))
        Thread { cleanAttachments() }.start()
        baselines.putAll(c.baselines.filterKeys { it in ids })
        scope.launch {
            var tick = 0
            while (true) {
                delay(60_000L)
                closeIdleStores()
                if (++tick % 10 == 0) syncSpamQuietly()
            }
        }
    }

    fun account(id: String) = accounts.value.firstOrNull { it.id == id }
    fun password(a: Account): String = store.password(a.id) ?: error("No password saved for ${a.email}. Remove and add the account again.")

    private val persistPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val persistLock = Any()

    /** Saves the lists shortly: a burst of changes (a sync, its snippets, the prefetch) becomes one write. */
    private fun persist() {
        if (persistPending.compareAndSet(false, true)) scope.launch { delay(800); persistNow() }
    }

    /** Saves right now. The snapshot is taken inside the lock, so an older state can never be written after a newer one. */
    fun persistNow() {
        persistPending.set(false)
        synchronized(persistLock) {
            store.saveCache(CacheFile(inboxes.value, folders.value, folderLists.value.mapValues { it.value.take(Imap.LIST_SIZE) }, HashMap(baselines)))
        }
    }

    private fun alive(a: Account) = accounts.value.any { it.id == a.id }
    private fun setFolders(a: Account, list: List<FolderInfo>) = folders.update { if (alive(a)) it + (a.id to list) else it }

    fun setStatus(accountId: String, s: PushStatus) = status.update { it + (accountId to s) }

    fun find(key: String): MailItem? =
        inbox.value.firstOrNull { it.key == key } ?: folderLists.value.values.asSequence().flatten().firstOrNull { it.key == key }

    // ---------------------------------------------------------------- accounts

    /** Signs in to IMAP and SMTP; saves the account only if both work. Returns an error sentence or null. */
    suspend fun addAccount(a: Account, password: String): String? = withContext(Dispatchers.IO) {
        try {
            val s = Imap.connect(a, password)
            val fl = try { Imap.folders(s) } finally { runCatching { s.close() } }
            Imap.checkSmtp(a, password)
            store.save(a, password)
            accounts.value = store.accounts()
            folders.update { it + (a.id to fl) }
            persistNow()
            null
        } catch (e: Exception) {
            Imap.friendly(e)
        }
    }

    fun removeAccount(id: String) {
        store.remove(id)
        accounts.value = store.accounts()
        inboxes.update { it - id }
        folders.update { it - id }
        folderLists.update { m -> m.filterKeys { !it.startsWith("$id\u0001") } }
        status.update { it - id }
        baselines.remove(id)
        failedBodies.forgetAccount(id)
        runCatching { bodies.removeAccount(id) }
        uiStores.remove(id)?.let { s -> scope.launch { runCatching { s.close() } } }
        Notifier.cancelAccount(id)
        scope.launch { persistNow() }
    }

    // ---------------------------------------------------------------- connections for the UI

    /** Runs [block] on a cached, signed-in store for [a]; reconnects once if the connection had dropped. */
    private fun <T> withStore(a: Account, block: (IMAPStore) -> T): T = synchronized(uiLocks.getOrPut(a.id) { Any() }) {
        fun fresh(): IMAPStore = Imap.connect(a, password(a)).also { uiStores[a.id] = it }
        var s = uiStores[a.id]?.takeIf { runCatching { it.isConnected }.getOrDefault(false) } ?: fresh()
        try {
            block(s)
        } catch (e: Exception) {
            if (e !is StoreClosedException && e !is FolderClosedException && e.cause !is java.io.IOException) throw e
            runCatching { s.close() }
            s = fresh()
            block(s)
        } finally {
            uiLastUse[a.id] = System.currentTimeMillis()
        }
    }

    /** The UI's cached connections are closed after a few idle minutes (servers such as Gmail limit connections per account). */
    private fun closeIdleStores() {
        for (id in uiStores.keys.toList()) {
            synchronized(uiLocks.getOrPut(id) { Any() }) {
                if (System.currentTimeMillis() - (uiLastUse[id] ?: 0L) > 3 * 60_000L) uiStores.remove(id)?.let { runCatching { it.close() } }
            }
        }
    }

    private fun <T> withFolder(a: Account, name: String, mode: Int, block: (IMAPStore, IMAPFolder) -> T): T = withStore(a) { s ->
        val f = s.getFolder(name) as IMAPFolder
        f.open(mode)
        try { block(s, f) } finally { runCatching { if (f.isOpen) f.close(false) } }
    }

    // ---------------------------------------------------------------- inbox sync

    /**
     * Re-reads the newest messages of an account's open INBOX, keeps known snippets, reads snippets for the newest
     * ones that lack them, and (with [notify]) posts a notification for unread mail newer than the baseline.
     * Used both by pull-to-refresh and by the push connection after every IDLE wake-up.
     */
    fun syncOpenInbox(a: Account, f: IMAPFolder, notify: Boolean) = synchronized(syncLocks.getOrPut(a.id) { Any() }) {
        if (!alive(a)) return@synchronized
        val fetched = Imap.latest(f, a)
        val before = inboxes.value[a.id].orEmpty()
        val known = before.associateBy { it.key }
        var items = fetched.map { it.copy(snippet = known[it.key]?.snippet) }
        val uv = f.uidValidity
        val bl = baselines[a.id]
        val maxUid = items.maxOfOrNull { it.uid } ?: 0L
        val fresh = if (bl == null || bl.uidValidity != uv) emptyList() else items.filter { it.uid > bl.maxUid && !it.seen }
        val newBaseline = Baseline(uv, maxOf(if (bl?.uidValidity == uv) bl.maxUid else 0L, maxUid))
        baselines[a.id] = newBaseline
        // Snippets come from the phone's cached bodies. Only brand-new mail is downloaded here (a few at most, so the
        // notification has a preview and push is never held up); the rest is filled in by the background prefetch.
        val freshKeys = fresh.map { it.key }.toSet()
        items = withSnippets(a, f, items, limit = 25, maxDownloads = 5) { it.key in freshKeys }
        val changed = items != before
        if (changed) inboxes.update { m -> if (alive(a)) m + (a.id to items) else m }
        // The baseline is what stops old mail being notified twice, so it is saved at once; the lists can wait a moment.
        if (bl != newBaseline) persistNow() else if (changed) persist()
        val byKey = items.associateBy { it.key }
        if (notify) Notifier.newMail(a, fresh.mapNotNull { byKey[it.key] })
        Notifier.dropStale(a.id, items)
        syncSpamQuietly()
        prefetchBodies(a)
    }

    fun isReady() = ::app.isInitialized

    private fun refreshAccount(a: Account, notify: Boolean) {
        withFolder(a, "INBOX", Folder.READ_ONLY) { s, f ->
            syncOpenInbox(a, f, notify)
            if (folders.value[a.id].isNullOrEmpty()) setFolders(a, Imap.folders(s))
        }
    }

    /** Pull-to-refresh, and the background fallback when the push service can't run. */
    /**
     * A refresh the user pulled for: [ref]'s folder, or every inbox when null. Answers with what to say about it, or null when it is
     * taking so long that the page shouldn't wait (it goes on in the background).
     */
    suspend fun pull(ref: FolderRef?): String? {
        fun items() = if (ref == null) inboxes.value.values.flatten() else folderLists.value[ref.key].orEmpty()
        val before = items()
        val work = scope.async { if (ref == null) refreshAll() else loadFolder(ref) }
        val ok = withTimeoutOrNull(15_000) { work.await() } ?: return null
        val new = MailItem.newSince(before, items())
        return if (new > 0) "$new new" else if (ok) "Up to date" else "Could not refresh"
    }

    /** True if every account could be reached. */
    suspend fun refreshAll(notify: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        refreshing.value = true
        try {
            val errors = accounts.value.map { a ->
                async {
                    runCatching {
                        refreshAccount(a, notify)
                        runCatching { setFolders(a, withStore(a) { Imap.folders(it) }) }
                    }.exceptionOrNull()?.let { "${a.email}: ${Imap.friendly(it)}" }
                }
            }.awaitAll().filterNotNull()
            persistNow()
            syncSpamQuietly(force = true)
            errors.firstOrNull()?.let { messages.tryEmit(it) }
            errors.isEmpty()
        } finally {
            refreshing.value = false
        }
    }

    /** True if the folder could be read. */
    suspend fun loadFolder(ref: FolderRef): Boolean = withContext(Dispatchers.IO) {
        if (ref.isUnifiedSpam) return@withContext loadUnifiedSpam(ref)
        val a = account(ref.accountId) ?: return@withContext false
        loadingFolder.value = ref.key
        try {
            val list = withFolder(a, ref.fullName, Folder.READ_ONLY) { _, f ->
                val known = folderLists.value[ref.key].orEmpty().associateBy { it.key }
                val items = Imap.latest(f, a).map { it.copy(snippet = known[it.key]?.snippet) }
                withSnippets(a, f, items, limit = 25)
            }
            folderLists.update { it + (ref.key to list) }
            true
        } catch (e: Exception) {
            messages.tryEmit(Imap.friendly(e))
            false
        } finally {
            loadingFolder.value = null
        }
    }

    @Volatile private var lastSpamSync = 0L

    /**
     * Keeps the unified Spam & junk list fresh in the background, never notifying. Runs at most every few minutes:
     * after inbox syncs (push wake-ups, refreshes) and on a 10-minute timer while the app's process is alive.
     */
    fun syncSpamQuietly(force: Boolean = false) {
        if (accounts.value.isEmpty() || !uiVisible) return
        if (!force && System.currentTimeMillis() - lastSpamSync < 5 * 60_000L) return
        lastSpamSync = System.currentTimeMillis()
        scope.launch { runCatching { loadUnifiedSpam(FolderRef.unifiedSpam, quiet = true) } }
    }

    /** Every account's Spam/Junk folder, merged newest first (each message keeps its account tag). */
    private suspend fun loadUnifiedSpam(ref: FolderRef, quiet: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        if (!quiet) loadingFolder.value = ref.key
        lastSpamSync = System.currentTimeMillis()
        try {
            val known = folderLists.value[ref.key].orEmpty().associateBy { it.key }
            val parts = accounts.value.map { a ->
                async {
                    runCatching {
                        withStore(a) { s ->
                            val spam = folderOf(a, s, FolderKind.Spam) ?: return@withStore emptyList()
                            val f = s.getFolder(spam.fullName) as IMAPFolder
                            f.open(Folder.READ_ONLY)
                            try {
                                withSnippets(a, f, Imap.latest(f, a).map { it.copy(snippet = known[it.key]?.snippet) }, limit = 15)
                            } finally { runCatching { f.close(false) } }
                        }
                    }.onFailure { failed.set(true); if (!quiet) messages.tryEmit("${a.email}: ${Imap.friendly(it)}") }
                        // Keep what we had for an account that couldn't be reached this time.
                        .getOrDefault(known.values.filter { it.accountId == a.id })
                }
            }.awaitAll()
            folderLists.update { it + (ref.key to parts.flatten().sortedByDescending { m -> m.date }) }
            !failed.get()
        } finally {
            if (!quiet) loadingFolder.value = null
        }
    }

    // ---------------------------------------------------------------- reading and actions

    /** Downloads the message text and marks it read. */
    /**
     * The message's text. From the phone's cache when it's there (instant, also offline); otherwise from the server, and
     * then kept. Marking it read happens in the background so it never delays showing the message.
     */
    suspend fun open(item: MailItem): Body = withContext(Dispatchers.IO) {
        val a = account(item.accountId) ?: error("Account removed")
        val cached = bodies.get(a.id, item.key)
        val body = if (cached != null) {
            if (!item.seen) scope.launch { runCatching { markSeenOnServer(a, item) }.onFailure { messages.tryEmit(Imap.friendly(it)) } }
            cached
        } else {
            withFolder(a, item.folder, Folder.READ_WRITE) { _, f ->
                val m = f.getMessageByUID(item.uid) ?: error("This message is no longer on the server.")
                val b = Imap.body(m)
                if (!item.seen) m.setFlag(Flags.Flag.SEEN, true)
                b
            }.also { bodies.put(a.id, item.key, it) }
        }
        patch(item.key) { it.copy(seen = true, snippet = it.snippet ?: TextUtil.snippet(body.plain)) }
        Notifier.cancel(item.key)
        body
    }

    /** Downloads one attachment into the app's cache (kept for a day) and returns the file. */
    suspend fun downloadAttachment(item: MailItem, att: Attachment): java.io.File = withContext(Dispatchers.IO) {
        val a = account(item.accountId) ?: error("Account removed")
        val safeName = att.name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trim().trim('.').ifEmpty { "attachment" }.take(100)
        val h = java.security.MessageDigest.getInstance("SHA-1").digest("${item.key}/${att.path}".toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        val dir = java.io.File(app.cacheDir, "attachments/$h").apply { mkdirs() }
        val out = java.io.File(dir, safeName)
        if (!out.isFile || out.length() == 0L) {
            val tmp = java.io.File(dir, "$safeName.part")
            try {
                withFolder(a, item.folder, Folder.READ_ONLY) { _, f -> Imap.downloadAttachment(f, item.uid, att, tmp) }
                if (!tmp.renameTo(out)) error("Couldn't save the attachment.")
            } finally { tmp.delete() }
        }
        out
    }

    /** Removes downloaded attachments older than a day. */
    private fun cleanAttachments() = runCatching {
        val cutoff = System.currentTimeMillis() - 24 * 3600_000L
        java.io.File(app.cacheDir, "attachments").listFiles()?.forEach { d -> if (d.lastModified() < cutoff) d.deleteRecursively() }
    }

    private fun markSeenOnServer(a: Account, item: MailItem) = withFolder(a, item.folder, Folder.READ_WRITE) { _, f ->
        f.getMessageByUID(item.uid)?.setFlag(Flags.Flag.SEEN, true)
    }

    // ---------------------------------------------------------------- offline cache

    lateinit var bodies: BodyCache; private set
    private val prefetching = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** The newest messages fetched at once; the rest of the chosen cache size follows in the background. */
    const val FIRST_BATCH = 10

    /**
     * Downloads the text of the newest inbox messages that aren't on the phone yet: the first [FIRST_BATCH] straight away,
     * then up to the size chosen in Settings, one message at a time over its own connection so push is never held up.
     */
    fun prefetchBodies(a: Account) {
        if (!prefetching.add(a.id)) { prefetchAgain.add(a.id); return } // newer mail arrived meanwhile: go round again
        scope.launch {
            try {
                val limit = prefs.cacheSize.value
                val items = inboxes.value[a.id].orEmpty().sortedByDescending { it.date }
                // The chosen number of newest messages, plus any of the newest 25 still lacking a list preview.
                // Messages whose body failed recently are left out, so a broken one doesn't open a connection on every wake-up.
                val want = (items.take(limit) + items.take(25).filter { it.snippet == null }).distinctBy { it.key }
                    .filter { !bodies.has(a.id, it.key) && failedBodies.shouldTry(a.id, it.key) }
                for (m in items.take(25)) if (m.snippet == null) bodies.get(a.id, m.key)?.let { setSnippet(m.key, TextUtil.snippet(it.plain)) }
                if (want.isNotEmpty()) {
                    // Its own connection, so the UI's (and its lock) is never held while this downloads.
                    val s = Imap.connect(a, password(a))
                    try {
                        val f = s.getFolder("INBOX") as IMAPFolder
                        f.open(Folder.READ_ONLY)
                        try {
                            // Ten at a time: one round trip for their structure, then only their text parts.
                            for (batch in want.chunked(10)) {
                                if (!alive(a) || prefs.cacheSize.value < limit) break
                                for ((key, b) in downloadBodies(a, f, batch)) setSnippet(key, TextUtil.snippet(b.plain))
                                persist()
                            }
                        } finally { runCatching { if (f.isOpen) f.close(false) } }
                    } finally { runCatching { s.close() } }
                    persist()
                }
                bodies.trim(maxOf(300, limit * accounts.value.size.coerceAtLeast(1) * 2))
            } catch (_: Exception) {
            } finally {
                prefetching.remove(a.id)
                if (prefetchAgain.remove(a.id)) prefetchBodies(a)
            }
        }
    }

    private val prefetchAgain = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Bodies that failed to download or parse: skipped for an hour, so they aren't retried on every wake-up. */
    private val failedBodies = RetryGate()

    /**
     * Fills in the snippet of the newest [limit] [items] that lack one: from the phone's cached bodies, else (for at most
     * [maxDownloads] items that [mayDownload] allows) downloaded in one batch over the connection that has [f] open. Bodies
     * downloaded here are kept in [bodies], so opening the message later is instant. Download errors leave snippets empty.
     */
    private fun withSnippets(
        a: Account, f: IMAPFolder, items: List<MailItem>, limit: Int,
        maxDownloads: Int = Int.MAX_VALUE, mayDownload: (MailItem) -> Boolean = { true },
    ): List<MailItem> {
        val found = HashMap<String, String>()
        val need = ArrayList<MailItem>()
        for (m in items.take(limit)) {
            if (m.snippet != null) continue
            val cached = bodies.get(a.id, m.key)
            if (cached != null) found[m.key] = TextUtil.snippet(cached.plain)
            else if (need.size < maxDownloads && mayDownload(m) && failedBodies.shouldTry(a.id, m.key)) need += m
        }
        runCatching { downloadBodies(a, f, need) }.getOrNull()?.forEach { (k, b) -> found[k] = TextUtil.snippet(b.plain) }
        if (found.isEmpty()) return items
        return items.map { m -> found[m.key]?.let { s -> m.copy(snippet = s) } ?: m }
    }

    /**
     * Downloads the bodies of [items] from the open folder [f] in one batch, keeps them in [bodies] and returns them by
     * message key. A body that is gone or fails is remembered in [failedBodies]; a lost connection throws (and is not).
     */
    private fun downloadBodies(a: Account, f: IMAPFolder, items: List<MailItem>): Map<String, Body> {
        if (items.isEmpty()) return emptyMap()
        val got = Imap.fetchBodies(f, items.map { it.uid })
        val out = HashMap<String, Body>()
        for (m in items) {
            val b = got[m.uid]
            if (b == null) { failedBodies.failed(a.id, m.key); continue }
            failedBodies.succeeded(a.id, m.key)
            bodies.put(a.id, m.key, b)
            out[m.key] = b
        }
        return out
    }

    private fun setSnippet(key: String, snippet: String) {
        inboxes.update { m -> m.mapValues { (_, l) -> l.map { if (it.key == key && it.snippet == null) it.copy(snippet = snippet) else it } } }
    }

    fun clearBodyCache() { bodies.clear() }

    private fun patch(key: String, fn: (MailItem) -> MailItem) {
        inboxes.update { m -> m.mapValues { (_, l) -> l.map { if (it.key == key) fn(it) else it } } }
        folderLists.update { m -> m.mapValues { (_, l) -> l.map { if (it.key == key) fn(it) else it } } }
        scope.launch { persist() }
    }

    private fun drop(key: String) {
        inboxes.update { m -> m.mapValues { (_, l) -> l.filter { it.key != key } } }
        folderLists.update { m -> m.mapValues { (_, l) -> l.filter { it.key != key } } }
        Notifier.cancel(key)
        scope.launch { persist() }
    }

    private fun folderOf(a: Account, s: IMAPStore, vararg kinds: FolderKind): FolderInfo? {
        val list = folders.value[a.id].takeUnless { it.isNullOrEmpty() } ?: Imap.folders(s).also { fl -> folders.update { it + (a.id to fl) } }
        for (k in kinds) list.firstOrNull { it.kind == k }?.let { return it }
        return null
    }

    /** Runs an IMAP action on one message; the list is updated first and resynced if the action fails. */
    private suspend fun act(item: MailItem, optimistic: () -> Unit, block: (IMAPStore, IMAPFolder, Message) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val a = account(item.accountId) ?: return@withContext false
        optimistic()
        try {
            withFolder(a, item.folder, Folder.READ_WRITE) { s, f ->
                val m = f.getMessageByUID(item.uid) ?: return@withFolder
                block(s, f, m)
            }
            true
        } catch (e: Exception) {
            messages.tryEmit(Imap.friendly(e))
            // Put back whatever the optimistic update removed: the inbox, and the folder list (and Spam) it was shown in.
            runCatching { refreshAccount(a, notify = true) }
            if (!item.folder.equals("INBOX", true)) {
                runCatching { loadFolder(FolderRef(a.id, item.folder, item.folder)) }
                if (folders.value[a.id]?.firstOrNull { it.fullName == item.folder }?.kind == FolderKind.Spam)
                    runCatching { loadUnifiedSpam(FolderRef.unifiedSpam, quiet = true) }
            }
            false
        }
    }

    /** Gmail: out of the inbox into All mail. Elsewhere: into the Archive folder (created if there is none). */
    suspend fun archive(item: MailItem) = act(item, { drop(item.key) }) { s, f, m ->
        val a = account(item.accountId)!!
        val dest = (if (a.isGmail) folderOf(a, s, FolderKind.All, FolderKind.Archive) else folderOf(a, s, FolderKind.Archive))
            ?.let { s.getFolder(it.fullName) }
            ?: s.getFolder("Archive").also { if (!it.exists()) it.create(Folder.HOLDS_MESSAGES); folders.update { m2 -> m2 - a.id } }
        if (dest.fullName == f.fullName) return@act
        Imap.move(f, arrayOf(m), dest)
    }

    /** Out of Spam/Junk and back into the account's inbox. */
    suspend fun notSpam(item: MailItem) = act(item, { drop(item.key) }) { s, f, m ->
        Imap.move(f, arrayOf(m), s.getFolder("INBOX"))
    }

    /** To Trash; in Trash (or with no Trash folder) it is deleted for good. */
    suspend fun delete(item: MailItem) = act(item, { drop(item.key) }) { s, f, m ->
        val a = account(item.accountId)!!
        val trash = folderOf(a, s, FolderKind.Trash)
        if (trash == null || trash.fullName == f.fullName) {
            m.setFlag(Flags.Flag.DELETED, true)
            Imap.expunge(f, arrayOf(m))
        } else Imap.move(f, arrayOf(m), s.getFolder(trash.fullName))
    }

    suspend fun setSeen(item: MailItem, seen: Boolean) = act(item, { patch(item.key) { it.copy(seen = seen) }; if (seen) Notifier.cancel(item.key) }) { _, _, m ->
        m.setFlag(Flags.Flag.SEEN, seen)
    }

    suspend fun setFlagged(item: MailItem, flagged: Boolean) = act(item, { patch(item.key) { it.copy(flagged = flagged) } }) { _, _, m ->
        m.setFlag(Flags.Flag.FLAGGED, flagged)
    }

    /**
     * Sends with SMTP, then saves a copy in Sent, except where the server files sent mail itself (Gmail, Outlook.com /
     * Microsoft 365: see [app.onebox.data.Provider.savesSent]), which would otherwise show it twice. Returns an error sentence or null.
     */
    suspend fun send(
        a: Account, to: String, cc: String, subject: String, text: String, inReplyTo: String?, references: String? = null,
        html: String? = null, attachments: List<OutAttachment> = emptyList(),
    ): String? = withContext(Dispatchers.IO) {
        try {
            val pw = password(a)
            val msg = Imap.buildMessage(a, to, cc, subject, text, inReplyTo, references, html, attachments)
            Imap.send(a, pw, msg)
            if (!a.serverSavesSent) runCatching {
                withStore(a) { s ->
                    val sent = folderOf(a, s, FolderKind.Sent) ?: return@withStore
                    msg.setFlag(Flags.Flag.SEEN, true)
                    s.getFolder(sent.fullName).appendMessages(arrayOf(msg))
                }
            }
            null
        } catch (e: Exception) {
            Imap.friendly(e)
        }
    }

    /** Called by notification actions, which only have the key. */
    suspend fun byKey(key: String): MailItem? {
        find(key)?.let { return it }
        val (acc, folder, uid) = MailItem.parseKey(key) ?: return null
        val a = account(acc) ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                withFolder(a, folder, Folder.READ_ONLY) { _, f -> (f.getMessageByUID(uid) as? IMAPMessage)?.let { Imap.item(a, f, it) } }
            }.getOrNull()
        }
    }
}
