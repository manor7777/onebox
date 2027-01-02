package app.onebox.mail

import android.content.Context
import app.onebox.data.Codes
import app.onebox.data.Account
import app.onebox.data.ActionQueue
import app.onebox.data.Attachment
import app.onebox.data.Baseline
import app.onebox.data.BodyCache
import app.onebox.data.CacheFile
import app.onebox.data.DraftStore
import app.onebox.data.FolderInfo
import app.onebox.data.FolderKind
import app.onebox.data.FolderRef
import app.onebox.data.Folders
import app.onebox.data.MailItem
import app.onebox.data.MailOp
import app.onebox.data.MailSearch
import app.onebox.data.PendingAction
import app.onebox.data.Prefs
import app.onebox.data.PushStatus
import app.onebox.data.RetryGate
import app.onebox.data.Store
import app.onebox.data.TextUtil
import app.onebox.data.Unsubscribe
import app.onebox.push.ActionWorker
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        drafts = DraftStore(java.io.File(app.filesDir, "drafts"))
        queue = ActionQueue(java.io.File(app.filesDir, "actions.json"))
        Thread { cleanAttachments() }.start()
        baselines.putAll(c.baselines.filterKeys { it in ids })
        if (!queue.isEmpty()) ActionWorker.schedule(app, 0)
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
            ?: found.value.firstOrNull { it.key == key }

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
        queue.forgetAccount(id)
        found.update { l -> l.filter { it.accountId != id } }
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
        var items = queue.overlay(fetched).map { it.copy(snippet = known[it.key]?.goodSnippet()) }
        val uv = f.uidValidity
        val bl = baselines[a.id]
        val maxUid = fetched.maxOfOrNull { it.uid } ?: 0L
        val fresh = if (bl == null || bl.uidValidity != uv) emptyList() else items.filter { it.uid > bl.maxUid && !it.seen }
        val newBaseline = Baseline(uv, maxOf(if (bl?.uidValidity == uv) bl.maxUid else 0L, maxUid))
        baselines[a.id] = newBaseline
        // Snippets come from the phone's cached bodies. Only brand-new mail is downloaded here (a few at most, so the
        // notification has a preview and push is never held up); the rest is filled in by the background prefetch.
        val freshKeys = fresh.map { it.key }.toSet()
        items = withSnippets(a, f, items, limit = 25, maxDownloads = 5) { it.key in freshKeys }
        val changed = items != before
        // Laid over once more: something may have been archived while the previews were downloading.
        if (changed) inboxes.update { m -> if (alive(a)) m + (a.id to queue.overlay(items)) else m }
        // The baseline is what stops old mail being notified twice, so it is saved at once; the lists can wait a moment.
        if (bl != newBaseline) persistNow() else if (changed) persist()
        val byKey = items.associateBy { it.key }
        if (notify) Notifier.newMail(a, fresh.mapNotNull { byKey[it.key] })
        Notifier.dropStale(a.id, items)
        syncSpamQuietly()
        prefetchBodies(a)
        if (queue.due().isNotEmpty()) scope.launch { carryOut() } // the server can be reached again
    }

    /** Null for a preview made before stand-in text was recognised, so it is made again from the stored message. */
    private fun MailItem.goodSnippet() = snippet?.takeUnless(TextUtil::isStandIn)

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
        if (ref.isUnified) return@withContext loadUnified(ref)
        val a = account(ref.accountId) ?: return@withContext false
        loadingFolder.value = ref.key
        try {
            val list = withFolder(a, ref.fullName, Folder.READ_ONLY) { _, f ->
                val known = folderLists.value[ref.key].orEmpty().associateBy { it.key }
                val items = Imap.latest(f, a).map { it.copy(snippet = known[it.key]?.goodSnippet()) }
                withSnippets(a, f, items, limit = 25)
            }
            folderLists.update { it + (ref.key to queue.overlay(list)) }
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
     * Keeps the unified Spam list fresh in the background, never notifying. Runs at most every few minutes:
     * after inbox syncs (push wake-ups, refreshes) and on a 10-minute timer while the app's process is alive.
     */
    fun syncSpamQuietly(force: Boolean = false) {
        if (accounts.value.isEmpty() || !uiVisible) return
        if (!force && System.currentTimeMillis() - lastSpamSync < 5 * 60_000L) return
        lastSpamSync = System.currentTimeMillis()
        scope.launch { runCatching { loadUnified(FolderRef.unifiedSpam, quiet = true) } }
    }

    /** Every account's Spam/Junk or Archive folder, merged newest first (each message keeps its account tag). */
    private suspend fun loadUnified(ref: FolderRef, quiet: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        if (!quiet) loadingFolder.value = ref.key
        val kind = ref.unifiedKind!!
        if (kind == FolderKind.Spam) lastSpamSync = System.currentTimeMillis()
        try {
            val known = folderLists.value[ref.key].orEmpty().associateBy { it.key }
            val parts = accounts.value.map { a ->
                async {
                    runCatching {
                        withStore(a) { s ->
                            val info = folderOf(a, s, kind) ?: return@withStore emptyList()
                            val f = s.getFolder(info.fullName) as IMAPFolder
                            f.open(Folder.READ_ONLY)
                            try {
                                withSnippets(a, f, Imap.latest(f, a).map { it.copy(snippet = known[it.key]?.goodSnippet()) }, limit = 15)
                            } finally { runCatching { f.close(false) } }
                        }
                    }.onFailure { failed.set(true); if (!quiet) messages.tryEmit("${a.email}: ${Imap.friendly(it)}") }
                        // Keep what we had for an account that couldn't be reached this time.
                        .getOrDefault(known.values.filter { it.accountId == a.id })
                }
            }.awaitAll()
            folderLists.update { it + (ref.key to queue.overlay(parts.flatten()).sortedByDescending { m -> m.date }) }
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
            if (!item.seen) enqueue(item.key, MailOp.Read, item)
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
        found.update { l -> l.map { if (it.key == key) fn(it) else it } }
        scope.launch { persist() }
    }

    private fun drop(key: String) {
        inboxes.update { m -> m.mapValues { (_, l) -> l.filter { it.key != key } } }
        folderLists.update { m -> m.mapValues { (_, l) -> l.filter { it.key != key } } }
        found.update { l -> l.filter { it.key != key } }
        Notifier.cancel(key)
        scope.launch { persist() }
    }

    private fun folderOf(a: Account, s: IMAPStore, vararg kinds: FolderKind): FolderInfo? {
        val list = folders.value[a.id].takeUnless { it.isNullOrEmpty() } ?: Imap.folders(s).also { fl -> folders.update { it + (a.id to fl) } }
        for (k in kinds) (if (k == FolderKind.Archive) Folders.archive(list, a.isGmail) else list.firstOrNull { it.kind == k })?.let { return it }
        return null
    }

    // ---------------------------------------------------------------- actions: shown at once, done on the server when it can be reached

    private lateinit var queue: ActionQueue
    /** Unsent mail kept on this phone. */
    lateinit var drafts: DraftStore; private set

    /** How long an archived or deleted message waits before the server is told, so it can be undone. */
    const val UNDO_MS = 5_000L

    /** What the Undo bar offers to take back. */
    class UndoOffer(val label: String, val undo: () -> Unit)
    val undo = MutableStateFlow<UndoOffer?>(null)

    /** Shows the change in every list now and queues it for the server. With [undoable] it first waits [UNDO_MS]. */
    private fun enqueue(key: String, op: MailOp, item: MailItem?, undoable: Boolean = false): PendingAction {
        val wait = if (undoable) UNDO_MS + 500 else 0L
        val p = queue.add(key, op, item, wait)
        when (op) {
            MailOp.Archive, MailOp.Delete, MailOp.NotSpam -> drop(key)
            MailOp.AlsoInbox -> {}
            MailOp.Read -> { patch(key) { it.copy(seen = true) }; Notifier.cancel(key) }
            MailOp.Unread -> patch(key) { it.copy(seen = false) }
            MailOp.Star -> patch(key) { it.copy(flagged = true) }
            MailOp.Unstar -> patch(key) { it.copy(flagged = false) }
        }
        // Done from here when its time comes; the worker is for when that fails or the app is gone by then.
        scope.launch { delay(wait); carryOut() }
        ActionWorker.schedule(app, if (undoable) wait + 1_000 else 0)
        return p
    }

    private fun remove(item: MailItem, op: MailOp, label: String) {
        val wasFound = found.value.any { it.key == item.key }
        val p = enqueue(item.key, op, item, undoable = true)
        undo.value = UndoOffer(label) {
            if (!queue.undo(p)) messages.tryEmit("Too late to undo")
            else { putBack(item); if (wasFound) found.update { MailSearch.merge(it, listOf(item)) } }
        }
    }

    /** Shows a message again in the lists of the folder it is in. */
    private fun putBack(item: MailItem) {
        if (account(item.accountId) == null) return
        fun List<MailItem>.with() = MailSearch.merge(this, listOf(item))
        if (item.folder.equals("INBOX", true)) inboxes.update { it + (item.accountId to it[item.accountId].orEmpty().with()) }
        val unified = FolderRef.unified(folders.value[item.accountId]?.firstOrNull { it.fullName == item.folder }?.kind)
        folderLists.update { m -> m.mapValues { (k, l) -> if (k == FolderRef(item.accountId, item.folder, "").key || k == unified?.key) l.with() else l } }
        persist()
    }

    private val carrying = Mutex()

    /**
     * Carries out every queued action whose time has come. Actions wait for the next try while their server can't be reached; one
     * that the server refuses is dropped and the message put back. True if nothing that is due is left.
     */
    suspend fun carryOut(): Boolean = withContext(Dispatchers.IO) {
        carrying.withLock {
            val unreachable = HashSet<String>()
            // The same done to many messages of a folder (see sweep) goes to the server as one.
            for (group in queue.due().groupBy { p -> MailItem.parseKey(p.key)?.let { Triple(it.first, it.second, p.op) } }) {
                val a = group.key?.let { account(it.first) }
                if (a != null && a.id in unreachable) continue
                for (ps in group.value.chunked(200)) {
                    val mine = ps.filter { queue.begin(it) }
                    if (mine.isEmpty()) continue
                    if (a == null) { queue.finish(mine, ok = false); continue }
                    try {
                        perform(a, group.key!!.second, group.key!!.third, mine.mapNotNull { MailItem.parseKey(it.key)?.third })
                        queue.finish(mine, ok = true)
                        // Show it there now, rather than when push notices, and without notifying mail you have just had in hand.
                        if (group.key!!.third == MailOp.NotSpam || group.key!!.third == MailOp.AlsoInbox) runCatching { refreshAccount(a, notify = false) }
                    } catch (e: Exception) {
                        // After three days it is more honest to show the message again than to keep pretending.
                        if (Imap.isConnectionProblem(e) && System.currentTimeMillis() - mine.first().createdAt < 3 * 24 * 3600_000L) {
                            mine.forEach { queue.postpone(it) }
                            unreachable += a.id
                            break
                        }
                        queue.finish(mine, ok = false)
                        messages.tryEmit(Imap.friendly(e))
                        for (p in mine) p.item?.let { item -> if (p.op.removes) putBack(item) else patch(p.key) { it.copy(seen = item.seen, flagged = item.flagged) } }
                    }
                }
            }
            queue.due().isEmpty()
        }
    }

    private fun perform(a: Account, folder: String, op: MailOp, uids: List<Long>) {
        withFolder(a, folder, Folder.READ_WRITE) { s, f ->
            val msgs = f.getMessagesByUID(uids.toLongArray()).filterNotNull().toTypedArray<Message>()
            if (msgs.isEmpty()) return@withFolder // already moved or deleted elsewhere
            when (op) {
                // Into the Archive folder (created if there is none). On Gmail that is a label: the mail leaves the inbox, is in All mail
                // as ever, and can be told from the rest of it. Should Gmail refuse the label, All mail alone will do.
                MailOp.Archive -> {
                    val dest = folderOf(a, s, FolderKind.Archive)?.let { s.getFolder(it.fullName) }
                        ?: s.getFolder("Archive").takeIf { it.exists() || runCatching { it.create(Folder.HOLDS_MESSAGES) }.getOrDefault(false) }?.also { setFolders(a, Imap.folders(s)) }
                        ?: s.getFolder(folderOf(a, s, FolderKind.All)?.fullName ?: error("The server has no Archive folder and refused to make one."))
                    if (dest.fullName != f.fullName) Imap.move(f, msgs, dest)
                }
                // To Trash; in Trash (or with no Trash folder) it is deleted for good.
                MailOp.Delete -> {
                    val trash = folderOf(a, s, FolderKind.Trash)
                    if (trash == null || trash.fullName == f.fullName) {
                        f.setFlags(msgs, Flags(Flags.Flag.DELETED), true)
                        Imap.expunge(f, msgs)
                    } else Imap.move(f, msgs, s.getFolder(trash.fullName))
                }
                MailOp.NotSpam -> Imap.move(f, msgs, s.getFolder("INBOX"))
                MailOp.AlsoInbox -> Imap.alsoToInbox(f, msgs, folderOf(a, s, FolderKind.Archive)?.let { s.getFolder(it.fullName) as IMAPFolder }, s.getFolder("INBOX"))
                MailOp.Read, MailOp.Unread -> f.setFlags(msgs, Flags(Flags.Flag.SEEN), op == MailOp.Read)
                MailOp.Star, MailOp.Unstar -> f.setFlags(msgs, Flags(Flags.Flag.FLAGGED), op == MailOp.Star)
            }
        }
    }

    fun archive(item: MailItem) = remove(item, MailOp.Archive, "Archived")
    fun delete(item: MailItem) = remove(item, MailOp.Delete, "Deleted")
    /** Out of Spam/Junk and back into the account's inbox. */
    fun notSpam(item: MailItem) = remove(item, MailOp.NotSpam, "Moved to the inbox")
    /** Out of the archive, the trash or any other folder and back into the account's inbox. */
    fun toInbox(item: MailItem) {
        val kind = folders.value[item.accountId]?.firstOrNull { it.fullName == item.folder }?.kind
        remove(item, if (kind == FolderKind.All) MailOp.AlsoInbox else MailOp.NotSpam, "Moved to the inbox")
    }
    fun setSeen(item: MailItem, seen: Boolean) { enqueue(item.key, if (seen) MailOp.Read else MailOp.Unread, item) }
    fun setFlagged(item: MailItem, flagged: Boolean) { enqueue(item.key, if (flagged) MailOp.Star else MailOp.Unstar, item) }

    /** A notification's button, which only has the key. There is nothing on screen to undo it with, so it doesn't wait. */
    fun fromNotification(key: String, op: MailOp) { enqueue(key, op, find(key)) }

    // ---------------------------------------------------------------- senders

    private fun <T> onInbox(a: Account, block: (IMAPStore, IMAPFolder) -> T): T {
        val s = Imap.connect(a, password(a)) // its own connection, so the page's isn't held up
        try {
            val f = s.getFolder("INBOX") as IMAPFolder
            f.open(Folder.READ_ONLY)
            try { return block(s, f) } finally { runCatching { f.close(false) } }
        } finally { runCatching { s.close() } }
    }

    /** Everything from [item]'s sender in that account's inbox, also what isn't on the phone. Starred mail is left out. Null if the server can't be reached. */
    suspend fun fromSender(item: MailItem): List<MailItem>? = withContext(Dispatchers.IO) {
        val a = account(item.accountId) ?: return@withContext null
        runCatching { queue.overlay(onInbox(a) { _, f -> Imap.from(f, a, item.fromAddr, 1000) }).filter { !it.flagged } }.getOrNull()
    }

    /** Archives [items] (of one account) together, to be undone together. */
    fun sweep(items: List<MailItem>) {
        if (items.isEmpty()) return
        // Only what is in the lists now is put back into them.
        val shown = items.mapNotNull { find(it.key) }
        val byKey = shown.associateBy { it.key }
        val ps = queue.addAll(items.associate { it.key to byKey[it.key] }, MailOp.Archive, UNDO_MS + 500)
        val keys = items.map { it.key }.toSet()
        inboxes.update { m -> m.mapValues { (_, l) -> l.filter { it.key !in keys } } }
        folderLists.update { m -> m.mapValues { (_, l) -> l.filter { it.key !in keys } } }
        found.update { l -> l.filter { it.key !in keys } }
        shown.forEach { if (!it.seen) Notifier.cancel(it.key) }
        persist()
        scope.launch { delay(UNDO_MS + 500); carryOut() }
        ActionWorker.schedule(app, UNDO_MS + 1_500)
        undo.value = UndoOffer("Archived ${items.size} message${if (items.size == 1) "" else "s"}") {
            if (queue.undo(ps)) shown.forEach(::putBack) else messages.tryEmit("Too late to undo")
        }
    }

    private val codes = ConcurrentHashMap<String, String>()

    /** What [codeIn] found before, without reading anything. */
    fun knownCode(m: MailItem): String? = codes[m.key]?.ifEmpty { null }

    /** The login code in [m], from its stored text if the list's preview is too short to hold it. Null if there is none. Reads files. */
    fun codeIn(m: MailItem): String? {
        codes[m.key]?.let { return it.ifEmpty { null } }
        val body = bodies.get(m.accountId, m.key)
        val code = Codes.find(m.subject, body?.plain ?: m.snippet.orEmpty())
        if (code != null || body != null) codes[m.key] = code.orEmpty()
        return code
    }

    private val firstMail = ConcurrentHashMap<String, Boolean>()

    /**
     * True if nothing else from [item]'s address is in the account and you never wrote to it, which is worth knowing when the mail says
     * it is from your bank. The mail server is asked once per sender; false if it can't be reached, as then nobody knows.
     */
    suspend fun isNewSender(item: MailItem): Boolean = withContext(Dispatchers.IO) {
        val addr = item.fromAddr.trim().lowercase()
        val a = account(item.accountId) ?: return@withContext false
        firstMail[item.key]?.let { return@withContext it }
        if (addr.isEmpty() || prefs.isKnown(addr) || addr in prefs.recipients.value || accounts.value.any { it.email.equals(addr, true) }) return@withContext false
        fun other(m: MailItem) = m.fromAddr.equals(addr, true) && m.key != item.key && (m.messageId == null || m.messageId != item.messageId)
        val spam = folders.value[a.id].orEmpty().filter { it.kind == FolderKind.Spam }.map { it.fullName }.toSet()
        if ((inbox.value + folderLists.value.values.flatten()).any { other(it) && it.folder !in spam }) { prefs.setKnown(addr); return@withContext false }
        val new = runCatching {
            onInbox(a) { s, f ->
                if (Imap.from(f, a, addr, 50).any(::other)) return@onInbox false
                val kinds = if (a.isGmail) listOf(FolderKind.All, FolderKind.Trash) else listOf(FolderKind.Archive, FolderKind.Trash)
                kinds.mapNotNull { folderOf(a, s, it) }.none { info ->
                    val g = s.getFolder(info.fullName) as IMAPFolder
                    g.open(Folder.READ_ONLY)
                    try { Imap.from(g, a, addr, 50).any(::other) } finally { runCatching { g.close(false) } }
                }
            }
        }.getOrNull() ?: return@withContext false
        if (new) firstMail[item.key] = true else prefs.setKnown(addr)
        new
    }

    // ---------------------------------------------------------------- search

    /** What the last search found, newest first. */
    val found = MutableStateFlow<List<MailItem>>(emptyList())

    /** What is on the phone already, at once and without a connection: [ref]'s list, every inbox when null, or every list. */
    fun searchHere(ref: FolderRef?, query: String, everywhere: Boolean): List<MailItem> {
        val words = MailSearch.words(query)
        val lists = when {
            everywhere -> (inbox.value + folderLists.value.values.flatten()).filter { ref == null || ref.isUnified || it.accountId == ref.accountId }
            ref == null -> inbox.value
            else -> folderLists.value[ref.key].orEmpty() + if (ref.fullName.equals("INBOX", true)) inboxes.value[ref.accountId].orEmpty() else emptyList()
        }
        return MailSearch.merge(lists.filter { MailSearch.matches(it, words) }, emptyList())
    }

    /**
     * Asks the mail servers: [ref]'s folder, or every account's inbox when null. [everywhere] also looks through archived and sent
     * mail (on Gmail, All mail has both). Each account answers on a connection of its own. Returns what was found, and an error
     * sentence if an account couldn't be searched.
     */
    suspend fun searchServers(ref: FolderRef?, query: String, everywhere: Boolean): Pair<List<MailItem>, String?> = withContext(Dispatchers.IO) {
        val words = MailSearch.words(query)
        val error = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val hits = accounts.value.filter { ref == null || ref.isUnified || it.id == ref.accountId }.map { a ->
            async {
                runCatching {
                    val s = Imap.connect(a, password(a))
                    try {
                        val names = when {
                            everywhere && a.isGmail -> listOfNotNull(folderOf(a, s, FolderKind.All)?.fullName ?: "INBOX")
                            everywhere -> listOf("INBOX") + listOfNotNull(folderOf(a, s, FolderKind.Archive)?.fullName, folderOf(a, s, FolderKind.Sent)?.fullName)
                            ref == null -> listOf("INBOX")
                            ref.isUnified -> listOfNotNull(folderOf(a, s, ref.unifiedKind!!)?.fullName)
                            else -> listOf(ref.fullName)
                        }
                        names.flatMap { n ->
                            val f = s.getFolder(n) as IMAPFolder
                            f.open(Folder.READ_ONLY)
                            try { Imap.search(f, a, words) } finally { runCatching { f.close(false) } }
                        }
                    } finally { runCatching { s.close() } }
                }.onFailure { error.set("${a.email}: ${Imap.friendly(it)}") }.getOrDefault(emptyList())
            }
        }.awaitAll().flatten()
        queue.overlay(hits).map { m -> m.copy(snippet = find(m.key)?.snippet ?: bodies.get(m.accountId, m.key)?.let { TextUtil.snippet(it.plain) }) } to error.get()
    }

    // ---------------------------------------------------------------- mailing lists

    /** How to unsubscribe from the list that sent [item], or null. Messages stored by an older version are looked up once. */
    suspend fun unsubscribeOf(item: MailItem, body: Body): Unsubscribe? = withContext(Dispatchers.IO) {
        if (body.unsubscribe != null) return@withContext Unsubscribe.parse(body.unsubscribe, body.unsubscribePost)
        val a = account(item.accountId) ?: return@withContext null
        runCatching {
            val (h, post) = withFolder(a, item.folder, Folder.READ_ONLY) { _, f -> f.getMessageByUID(item.uid)?.let(Imap::unsubscribeHeaders) } ?: return@runCatching null
            bodies.put(a.id, item.key, body.copy(unsubscribe = h, unsubscribePost = post))
            Unsubscribe.parse(h, post)
        }.getOrNull()
    }

    /** Unsubscribes without leaving the app: the list's one-click address, else its email. An error sentence, or null if it was asked. */
    suspend fun unsubscribe(item: MailItem, u: Unsubscribe): String? = withContext(Dispatchers.IO) {
        if (u.oneClick != null) {
            val ok = runCatching { Unsubscribe.post(u.oneClick) }.getOrDefault(false)
            if (ok) return@withContext null
            if (u.mail == null) return@withContext "The sender's server didn't accept it."
        }
        val a = account(item.accountId) ?: return@withContext "Account removed"
        val m = u.mail ?: return@withContext "This list can only be left on its web page."
        send(a, m.to, "", m.subject, m.body, null, remember = false)
    }

    /**
     * Sends with SMTP, then saves a copy in Sent, except where the server files sent mail itself (Gmail, Outlook.com /
     * Microsoft 365: see [app.onebox.data.Provider.savesSent]), which would otherwise show it twice. Returns an error sentence or null.
     */
    suspend fun send(
        a: Account, to: String, cc: String, subject: String, text: String, inReplyTo: String?, references: String? = null,
        html: String? = null, attachments: List<OutAttachment> = emptyList(), remember: Boolean = true,
    ): String? = withContext(Dispatchers.IO) {
        try {
            val pw = password(a)
            val msg = Imap.buildMessage(a, to, cc, subject, text, inReplyTo, references, html, attachments)
            Imap.send(a, pw, msg)
            if (remember) prefs.rememberRecipients(msg.allRecipients.orEmpty().mapNotNull { (it as? javax.mail.internet.InternetAddress)?.address })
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
