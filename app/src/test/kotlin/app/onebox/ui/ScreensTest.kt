package app.onebox.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.onebox.data.Account
import app.onebox.data.Attachment
import app.onebox.data.CacheFile
import app.onebox.data.FolderInfo
import app.onebox.data.FolderKind
import app.onebox.data.FolderRef
import app.onebox.data.MailItem
import app.onebox.data.PushStatus
import app.onebox.data.SavedDraft
import app.onebox.mail.Body
import app.onebox.mail.Mail
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws each screen with made-up mail, into app/build/screens. The plain Application keeps the push service out of it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = System.currentTimeMillis()
    private val home = Account("a", "sam@example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", nickname = "Personal", color = Account.palette[0])
    private val work = Account("b", "sam.taylor@work.example.com", imapHost = "imap.example.com", smtpHost = "smtp.example.com", nickname = "Work", color = Account.palette[1])
    private fun mail(a: Account, uid: Long, from: String, subject: String, snippet: String, age: Long, seen: Boolean, flagged: Boolean = false, folder: String = "INBOX") =
        MailItem(a.id, folder, uid, from, "${from.lowercase().replace(' ', '.')}@example.com", a.email, subject, now - age * 60_000, seen, flagged, snippet, toAddrs = a.email, ccAddrs = "alex@example.com")

    /** Mail reads its cache once per run, so every test finds this mail there. */
    @Before fun fill() {
        val dir = RuntimeEnvironment.getApplication().filesDir
        File(dir, "accounts.json").writeText("""{"accounts":${Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Account.serializer()), listOf(home, work))}}""")
        val folders = listOf("INBOX" to FolderKind.Inbox, "Sent" to FolderKind.Sent, "Drafts" to FolderKind.Drafts, "Trash" to FolderKind.Trash).map { (n, k) -> FolderInfo(n, if (n == "INBOX") "Inbox" else n, k) }
        val inbox = mapOf(
            home.id to listOf(
                mail(home, 9, "Maya Chen", "Dinner on Friday?", "Thought we could try the new place on the corner, around 7?", 2, seen = false),
                mail(home, 8, "Trailhead", "Weekend forecast", "Clear skies on Saturday with a light wind from the west.", 95, seen = true, flagged = true),
                mail(home, 7, "Atlas Weekly", "Five stories you missed", "This week: maps, tides and more.", 60 * 26, seen = true),
                mail(home, 6, "Priya Nair", "Photos from the walk", "Finally got round to sorting these. The one by the lake is my favourite.", 60 * 27, seen = true),
                mail(home, 5, "Riverside Library", "Your book is due back soon", "You can renew it online up to twice.", 60 * 52, seen = true),
            ),
            work.id to listOf(
                mail(work, 5, "Northwind Accounts", "Your statement is ready", "Your statement for this month is now available.", 31, seen = false),
                mail(work, 4, "Jonas", "Re: Launch notes", "Looks good to me, shipping tomorrow.", 60 * 25, seen = true),
                mail(work, 3, "Facilities", "Lift maintenance on Thursday", "The east lift will be out of use until noon.", 60 * 50, seen = true),
            ),
        )
        File(dir, "cache.json").writeText(Json.encodeToString(CacheFile.serializer(), CacheFile(inbox, mapOf(home.id to folders, work.id to folders))))
        Mail.init(RuntimeEnvironment.getApplication())
        Mail.accounts.value = listOf(home, work)
        Mail.status.value = mapOf(home.id to PushStatus.Live, work.id to PushStatus.Connecting)
        Mail.prefs.setListStyle("grouped")
        File(Mail.app.cacheDir, "bodies").mkdirs() // the first test's folder, which is cleared away after it
        Mail.bodies.put(home.id, MailItem.keyOf(home.id, "INBOX", 8), Body("<p>Hello</p><img src='https://example.com/x.png'>", "Hello", listOf(Attachment("map.pdf", 240_000, "application/pdf", "2"))))
        rule.waitUntil(5000) { Mail.inbox.value.isNotEmpty() }
    }

    private fun draw(name: String, mode: String = "dark", accent: String = DEFAULT_ACCENT, corners: String = CORNERS_SQUARE, content: @Composable () -> Unit) {
        rule.setContent { OneboxTheme(accent, mode, corners) { Surface(color = MaterialTheme.colorScheme.background, content = content) } }
        save(name)
    }

    private fun save(name: String, dialog: Boolean = false) {
        rule.waitForIdle()
        val view = if (dialog) org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView else rule.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bmp)) }
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable private fun Inbox(folder: FolderRef? = null, onOpen: (MailItem) -> Unit = {}, onCompose: () -> Unit = {}) = InboxScreen(folder, {}, onOpen, onCompose, {})

    @Test fun inbox() {
        val opened = mutableListOf<String>(); var composing = 0
        draw("inbox") { Inbox(onOpen = { opened += it.subject }, onCompose = { composing++ }) }
        rule.onNodeWithText("Dinner on Friday?").performClick()
        rule.onNodeWithText("Compose").performClick()
        assertEquals(listOf("Dinner on Friday?"), opened); assertEquals(1, composing)
        rule.onNodeWithContentDescription("Show unread only").performClick()
        rule.onNodeWithText("Unread · 2").assertIsDisplayed()
        rule.onNodeWithText("Weekend forecast").assertDoesNotExist()
        save("inbox-unread")
    }

    @Test fun pullingMovesThePage() {
        draw("pull") { Inbox() }
        rule.onNodeWithText("PULL TO REFRESH").assertDoesNotExist()
        val row = rule.onNodeWithText("Dinner on Friday?")
        fun drag(steps: Int, by: Int) = repeat(steps) { row.performTouchInput { moveBy(Offset(0f, by.dp.toPx())) }; rule.waitForIdle() }
        row.performTouchInput { down(center) }
        drag(7, 20)
        rule.onNodeWithText("PULL TO REFRESH").assertIsDisplayed()
        drag(5, 20)
        rule.onNodeWithText("RELEASE").assertIsDisplayed()
        save("pull")
        drag(14, -20) // back up again: letting go refreshes nothing
        row.performTouchInput { up() }
        rule.onNodeWithText("ONEBOX").assertDoesNotExist()
    }

    @Test fun aPulledRefreshSaysHowItWent() {
        var pulling = false
        draw("pull-plain") { PullPage({ "3 new" }) { pulled -> pulling = pulled; LazyColumn(Modifier.fillMaxSize()) { items(40) { Text("Row $it", Modifier.padding(16.dp)) } } } }
        rule.mainClock.autoAdvance = false
        val row = rule.onNodeWithText("Row 3")
        row.performTouchInput { down(center) }
        repeat(14) { row.performTouchInput { moveBy(Offset(0f, 20.dp.toPx())) }; rule.mainClock.advanceTimeBy(32) }
        row.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("REFRESHING").assertIsDisplayed(); save("pull-refreshing")
        assertTrue(pulling) // so the page hides its own loading line
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("3 NEW").assertIsDisplayed(); save("pull-done")
        rule.mainClock.advanceTimeBy(4000)
        rule.onNodeWithText("ONEBOX").assertDoesNotExist()
        assertTrue(!pulling)
    }

    @Test fun inboxLight() = draw("inbox-light", "light") { Inbox() }

    @Test fun inboxCards() { Mail.prefs.setListStyle("cards"); draw("inbox-cards", "black", "#C9A96A", CORNERS_SOFT) { Inbox() } }

    @Test fun welcome() { Mail.accounts.value = emptyList(); draw("welcome") { Inbox() }; rule.onNodeWithText("Add an account").assertIsDisplayed() }

    @Test fun menu() {
        val went = mutableListOf<String?>()
        if (home.id !in Mail.prefs.expanded.value) Mail.prefs.toggleExpanded(home.id)
        draw("menu") { Row { FolderDrawer(Mail.accounts.value, null, { went += it?.label }, {}, {}) } }
        rule.onNodeWithText("Sent").performClick()
        assertEquals(listOf<String?>("Sent"), went)
    }

    @Test fun message() {
        draw("message") { MessageScreen(MailItem.keyOf(home.id, "INBOX", 8), {}, { _, _, _ -> }, { _, _ -> }) }
        rule.waitUntil(5000) { runCatching { rule.onNodeWithText("map.pdf").assertExists() }.isSuccess }
        rule.onNodeWithText("Reply").performScrollTo().assertIsDisplayed()
        save("message")
    }

    @Test fun compose() = draw("compose") { ComposeScreen(Draft(to = "maya@example.com", subject = "Re: Dinner on Friday?")) {} }

    @Test fun addAccount() = draw("add-account", "light") { AddAccountScreen {} }

    @Test fun settings() {
        draw("settings") { SettingsScreen({}, {}) }
        rule.onNodeWithText("Corners").performScrollTo()
        save("settings-appearance")
    }

    // ---- drafts, undo, search, suggestions, unsubscribe

    @Test fun draftsAreInTheMenuOnlyWhenThereAreSome() {
        Mail.drafts.all.value.forEach { Mail.drafts.delete(it.id) }
        var opened = 0
        draw("menu-drafts") { Row { FolderDrawer(Mail.accounts.value, null, {}, {}, {}, { opened++ }) } }
        fun inMenu() = rule.onAllNodesWithText("Drafts").fetchSemanticsNodes().size
        val before = inMenu() // an open account has a Drafts folder of its own
        Mail.drafts.save(SavedDraft("d1", home.id, "maya@example.com", subject = "Friday", html = "<div>See you at seven</div>", updatedAt = now))
        rule.waitForIdle(); save("menu-drafts")
        assertEquals(before + 1, inMenu())
        rule.onAllNodesWithText("Drafts")[0].performClick(); assertEquals(1, opened)
        Mail.drafts.delete("d1")
    }

    @Test fun drafts() {
        Mail.drafts.save(SavedDraft("d1", home.id, "maya@example.com, ", subject = "Friday", html = "<div>See you at seven</div>", updatedAt = now))
        Mail.drafts.save(SavedDraft("d2", work.id, html = "<div>Notes for the launch</div>", updatedAt = now - 1000))
        val opened = mutableListOf<String>()
        draw("drafts") { DraftsScreen({}, { opened += it.id }) }
        rule.onNodeWithText("Friday").performClick(); assertEquals(listOf("d1"), opened)
        rule.onAllNodesWithContentDescription("Delete draft")[0].performClick()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Friday").assertDoesNotExist()
        assertEquals(listOf("d2"), Mail.drafts.all.value.map { it.id }); Mail.drafts.delete("d2")
    }

    @Test fun closingAMessageKeepsIt() {
        var closed = 0
        draw("compose-suggestions") { ComposeScreen(Draft(id = "c1")) { closed++ } }
        rule.onNodeWithText("Subject").performTextInput("Lunch")
        rule.onNodeWithText("To").performTextInput("may")
        rule.waitUntil(5000) { rule.onAllNodesWithText("maya.chen@example.com").fetchSemanticsNodes().isNotEmpty() }
        save("compose-suggestions")
        rule.onNodeWithText("maya.chen@example.com").performClick()
        rule.onNodeWithText("maya.chen@example.com, ").assertIsDisplayed()
        rule.onNodeWithContentDescription("Close and keep as a draft").performClick()
        rule.waitUntil(8000) { rule.mainClock.advanceTimeBy(500); closed == 1 }
        val d = Mail.drafts.get("c1")!!
        assertEquals("Lunch", d.subject); assertEquals("maya.chen@example.com, ", d.to)
        Mail.drafts.delete("c1")
    }

    @Test fun aMessageYouDidNotTouchIsNotKept() {
        var closed = 0
        rule.setContent { OneboxTheme { ComposeScreen(Draft(to = "maya@example.com", subject = "Re: Hi", body = "> quoted", id = "c2")) { closed++ } } }
        rule.onNodeWithContentDescription("Close and keep as a draft").performClick()
        rule.waitUntil(8000) { rule.mainClock.advanceTimeBy(500); closed == 1 }
        assertEquals(null, Mail.drafts.get("c2"))
    }

    @Test fun archivingCanBeUndone() {
        draw("undo") { Box(Modifier.fillMaxSize()) { Inbox(); UndoBar(Modifier.align(Alignment.BottomCenter)) } }
        val item = Mail.inbox.value.first { it.subject == "Dinner on Friday?" }
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { Mail.archive(item) }
        rule.waitUntil(3000) { rule.mainClock.advanceTimeByFrame(); rule.onAllNodesWithText("Dinner on Friday?").fetchSemanticsNodes().isEmpty() && rule.onAllNodesWithText("Archived").fetchSemanticsNodes().isNotEmpty() }
        save("undo")
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(3000) { rule.mainClock.advanceTimeByFrame(); rule.onAllNodesWithText("Dinner on Friday?").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    /** As if a sync said so. (Marking it in the app would be refused and taken back: these accounts have no password.) */
    @Suppress("UNCHECKED_CAST")
    private fun synced(key: String, seen: Boolean) {
        val inboxes = Mail::class.java.getDeclaredField("inboxes").apply { isAccessible = true }.get(Mail) as kotlinx.coroutines.flow.MutableStateFlow<Map<String, List<MailItem>>>
        inboxes.value = inboxes.value.mapValues { (_, l) -> l.map { if (it.key == key) it.copy(seen = seen) else it } }
        rule.waitUntil(3000) { Mail.find(key)!!.seen == seen }
        rule.waitForIdle()
    }

    @Test fun swipingToReadLeavesTheUnreadList() {
        val was = Mail.prefs.swipeRight.value
        Mail.prefs.setSwipe(true, "read")
        val item = Mail.inbox.value.first { it.subject == "Dinner on Friday?" }
        draw("unread-swiped") { Box(Modifier.fillMaxSize()) { Inbox(); UndoBar(Modifier.align(Alignment.BottomCenter)) } }
        rule.onNodeWithContentDescription("Show unread only").performClick()
        // Opened mail stays...
        rule.onNodeWithText("Your statement is ready").performClick()
        val other = Mail.inbox.value.first { it.subject == "Your statement is ready" }
        synced(other.key, true)
        rule.onNodeWithText("Unread · 1").assertIsDisplayed()
        rule.onNodeWithText("Your statement is ready").assertIsDisplayed()
        // ...mail read elsewhere goes...
        synced(item.key, true)
        rule.onNodeWithText("Dinner on Friday?").assertDoesNotExist()
        synced(item.key, false)
        // ...and a swipe to read offers Undo.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText("Dinner on Friday?").performTouchInput { down(center); repeat(14) { moveBy(Offset(20.dp.toPx(), 0f)) }; up() }
        fun there() = rule.onAllNodesWithText("Dinner on Friday?").fetchSemanticsNodes().isNotEmpty()
        // (Whether it is gone at this moment can't be told here: see synced.)
        rule.waitUntil(3000) { rule.mainClock.advanceTimeByFrame(); rule.onAllNodesWithText("Marked as read").fetchSemanticsNodes().isNotEmpty() }
        save("unread-swiped")
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(3000) { rule.mainClock.advanceTimeByFrame(); there() }
        synced(other.key, false); Mail.prefs.setSwipe(true, was)
    }

    @Test fun search() {
        val state = SearchState(null)
        val opened = mutableListOf<String>()
        draw("search") { SearchScreen(state, {}, { opened += it.subject }) }
        rule.onNodeWithText("Name, subject or words").performTextInput("maya dinner")
        rule.onNodeWithText("Dinner on Friday?").assertIsDisplayed()
        rule.onNodeWithText("Weekend forecast").assertDoesNotExist()
        save("search")
        rule.onNodeWithText("Dinner on Friday?").performClick(); assertEquals(listOf("Dinner on Friday?"), opened)
    }

    @Test fun noSpam() { draw("no-spam") { Inbox(FolderRef.unifiedSpam) }; rule.waitUntil(20_000) { rule.onAllNodesWithText("No spam. Hurray!").fetchSemanticsNodes().isNotEmpty() }; save("no-spam") }

    @Test fun aSenderCanBeMadeQuiet() {
        val key = MailItem.keyOf(home.id, "INBOX", 7)
        Mail.bodies.put(home.id, key, Body("<p>Hi</p><img src='https://t.example.com/o' width=1 height=1>", "Hi", emptyList(), "", ""))
        var mode by mutableStateOf("light")
        rule.setContent { OneboxTheme(DEFAULT_ACCENT, mode, CORNERS_SQUARE) { MessageScreen(key, {}, { _, _, _ -> }, { _, _ -> }) } }
        rule.waitUntil(5000) { rule.onAllNodesWithText("1 tracker blocked").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Atlas Weekly").performClick()
        rule.onNodeWithText("Quiet").performClick()
        assertEquals(setOf("atlas.weekly@example.com"), Mail.prefs.quietSenders.value)
        rule.waitUntil(5000) { rule.onAllNodesWithText("The mail server can't be reached right now.").fetchSemanticsNodes().isNotEmpty() }
        save("sender-options", dialog = true)
        mode = "dark"; save("sender-options-dark", dialog = true)
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithContentDescription("Quiet: no notifications").assertExists()
        save("sender-quiet")
        Mail.prefs.setQuiet("atlas.weekly@example.com", false)
    }

    @Test fun someSubjectsOfASenderCanBeQuiet() {
        val m = mail(home, 401, "Hosting Co", "Maintenance in progress #4821", "", 5, seen = false); val other = m.copy(uid = 402, subject = "You logged in on another device")
        var mode by mutableStateOf("light"); var list by mutableStateOf(false)
        rule.setContent { OneboxTheme(DEFAULT_ACCENT, mode, CORNERS_SQUARE) { Surface(color = MaterialTheme.colorScheme.background) { if (list) QuietSenders() else QuietSubjects(m, listOf(m, other)) } } }
        rule.onNodeWithText("Quiet by subject").performClick()
        rule.onNodeWithText("Maintenance in progress").assertIsDisplayed()
        rule.onNodeWithText("Matches 1 of their 2 messages in your inbox. The rest still notify you.").assertIsDisplayed()
        save("quiet-subject"); mode = "dark"; save("quiet-subject-dark")
        rule.onNodeWithText("Make quiet").performClick()
        rule.onNodeWithText("Add a subject").assertIsDisplayed(); save("quiet-subject-set")
        assertEquals(true, Mail.prefs.isQuiet(m)); assertEquals(false, Mail.prefs.isQuiet(other))
        list = true
        rule.onNodeWithText("hosting.co@example.com: “Maintenance in progress”").assertIsDisplayed()
        rule.onNodeWithContentDescription("Remove hosting.co@example.com: “Maintenance in progress”").performClick()
        assertEquals(emptySet<String>(), Mail.prefs.quietSubjects.value)
    }

    @Test fun loginCodesCanBeCopiedFromTheList() {
        val ctx = RuntimeEnvironment.getApplication()
        val long = mail(home, 201, "Peak Design", "Sign in to Peak Design", "Hi Sam", 3, seen = false)
        Mail.bodies.put(home.id, long.key, Body(null, "Hi Sam. " + "Welcome back. ".repeat(30) + "Your login code is 707122", emptyList()))
        val fresh = mail(work, 202, "Example", "482913 is your verification code", "", 9, seen = true)
        val old = mail(home, 203, "Old", "555111 is your login code", "Yesterday's", 3000, seen = true)
        // Looked up beforehand: under test, rows that look them up at once write state from several threads, which loses updates. (A phone has one.)
        assertEquals("707122", Mail.codeIn(long)); assertEquals("482913", Mail.codeIn(fresh)); Mail.codeIn(old)
        var mode by mutableStateOf("dark"); var opened = 0
        rule.setContent { OneboxTheme(DEFAULT_ACCENT, mode, CORNERS_SQUARE) { Surface(color = MaterialTheme.colorScheme.background) { androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            listOf(long, fresh, old).forEachIndexed { i, m -> ListRow(m, if (m.accountId == home.id) home else work, true, RowDensity.Default, i > 0) { opened++ } }
            MailRow(long, home, true) { opened++ }
        } } } }
        rule.onAllNodesWithText("Copy code: 707122").assertCountEquals(2); rule.onAllNodesWithText("Copy code: 482913").assertCountEquals(1)
        rule.onNodeWithText("Copy code: 555111").assertDoesNotExist()
        save("copy-code"); mode = "light"; save("copy-code-light")
        rule.onAllNodesWithText("Copy code: 707122")[0].performClick()
        assertEquals("707122", ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        assertEquals(0, opened)
    }

    @Test fun archiveIsOneListAndMailCanGoBack() {
        fun <T> state(name: String) = Mail::class.java.getDeclaredField(name).apply { isAccessible = true }.get(Mail) as kotlinx.coroutines.flow.MutableStateFlow<T>
        val folders = state<Map<String, List<FolderInfo>>>("folders"); val lists = state<Map<String, List<MailItem>>>("folderLists")
        val was = folders.value
        folders.value = was.mapValues { it.value + FolderInfo("Archive", "Archive", FolderKind.Archive) }
        val a = mail(home, 301, "Maya Lind", "Boat trip photos", "The best ones from Sunday", 60, seen = true, folder = "Archive")
        val b = mail(work, 302, "Northwind Accounts", "Invoice 2044", "Paid, thank you", 90, seen = true, folder = "Archive")
        lists.value += FolderRef.unifiedArchive.key to listOf(a, b)
        draw("archive") { Box(Modifier.fillMaxSize()) { Inbox(FolderRef.unifiedArchive); UndoBar(Modifier.align(Alignment.BottomCenter)) } }
        rule.onNodeWithText("Boat trip photos").assertIsDisplayed(); rule.onNodeWithText("Invoice 2044").assertIsDisplayed()
        // Search offers it beside the inbox.
        val s = SearchState(null); s.type("boat"); assertEquals(0, Mail.found.value.count { it.key == a.key })
        s.scope(false, archived = true); assertEquals(listOf(a.key), Mail.found.value.map { it.key }); s.type(""); s.scope(false)
        assertEquals("Archive", SearchState(FolderRef(home.id, "INBOX", "Inbox")).archive!!.fullName); assertEquals(null, SearchState(FolderRef.unifiedArchive).archive)
        // Back to the inbox, and undone: in the list again.
        rule.runOnUiThread { Mail.toInbox(a) }
        rule.waitUntil(3000) { lists.value[FolderRef.unifiedArchive.key]!!.none { it.key == a.key } }
        assertEquals("Moved to the inbox", Mail.undo.value!!.label)
        rule.runOnUiThread { Mail.undo.value!!.undo(); Mail.undo.value = null }
        rule.waitUntil(3000) { lists.value[FolderRef.unifiedArchive.key]!!.any { it.key == a.key } }
        lists.value -= FolderRef.unifiedArchive.key; folders.value = was
    }

    @Test fun archivedMailHasAMoveToInboxButton() {
        fun <T> state(name: String) = Mail::class.java.getDeclaredField(name).apply { isAccessible = true }.get(Mail) as kotlinx.coroutines.flow.MutableStateFlow<T>
        val folders = state<Map<String, List<FolderInfo>>>("folders"); val was = folders.value
        folders.value = was.mapValues { it.value + FolderInfo("Archive", "Archive", FolderKind.Archive) }
        val a = mail(home, 303, "Maya Lind", "Boat trip photos", "", 60, seen = true, folder = "Archive")
        Mail.bodies.put(home.id, a.key, Body(null, "The best ones from Sunday", emptyList(), "", ""))
        Mail.found.value = listOf(a); var back = 0
        draw("archived-message", "light") { MessageScreen(a.key, { back++ }, { _, _, _ -> }, { _, _ -> }) }
        save("archived-message")
        rule.onNodeWithContentDescription("Archive").assertDoesNotExist()
        rule.onNodeWithContentDescription("Move to inbox").performClick()
        assertEquals(1, back); assertEquals("Moved to the inbox", Mail.undo.value!!.label)
        rule.runOnUiThread { Mail.undo.value!!.undo(); Mail.undo.value = null; Mail.found.value = emptyList() }; folders.value = was
    }

    @Test fun sweepingIsUndoneAsOne() {
        val items = Mail.inbox.value.filter { it.accountId == home.id }.take(3)
        fun left() = Mail.inbox.value.count { m -> items.any { it.key == m.key } }
        // One more that isn't on the phone.
        Mail.sweep(items + items[0].copy(uid = 1))
        rule.waitUntil(3000) { left() == 0 }
        assertEquals("Archived 4 messages", Mail.undo.value!!.label)
        val n = Mail.inbox.value.size
        Mail.undo.value!!.undo(); Mail.undo.value = null
        rule.waitUntil(3000) { left() == 3 }
        assertEquals(n + 3, Mail.inbox.value.size)
    }

    @Test fun notificationsOfferTheCodeAndSpareQuietSenders() {
        val ctx = RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        app.onebox.push.Notifier.channels(ctx)
        fun m(uid: Long, from: String, subject: String) = mail(home, uid, from, subject, "", 0, seen = false)
        Mail.prefs.setQuiet("loud.shop@example.com", true)
        val quietRule = app.onebox.data.Quiet.rule("hosting.co@example.com", "maintenance in progress")!!; Mail.prefs.setQuietSubject(quietRule, true)
        app.onebox.push.Notifier.newMail(home, listOf(m(101, "Bank", "482913 is your login code"), m(102, "Loud Shop", "Sale"), m(103, "Maya", "Hello"), m(104, "Hosting Co", "Maintenance in progress"), m(105, "Hosting Co", "You logged in on another device")))
        fun buttons(uid: Long) = nm.activeNotifications.firstOrNull { it.tag == MailItem.keyOf(home.id, "INBOX", uid) }?.notification?.actions?.map { it.title.toString() }
        assertEquals(listOf("Copy 482913", "Mark as read", "Archive"), buttons(101)); assertEquals(null, buttons(102)); assertEquals(null, buttons(104)); assertEquals(3, buttons(105)!!.size); assertEquals(listOf("Mark as read", "Archive", "Reply"), buttons(103))
        app.onebox.push.NotificationActions().onReceive(ctx, android.content.Intent(app.onebox.push.NotificationActions.COPY).putExtra("open_key", "k").putExtra("code", "482913"))
        assertEquals("482913", ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
        Mail.prefs.setQuietSubject(quietRule, false); Mail.prefs.setQuiet("loud.shop@example.com", false); nm.cancelAll()
    }

    @Test fun mailingListsCanBeLeft() {
        Mail.bodies.put(home.id, MailItem.keyOf(home.id, "INBOX", 7), Body(null, "Five stories", emptyList(), "", "<https://lists.example.com/u>", "List-Unsubscribe=One-Click"))
        draw("unsubscribe", "light") { MessageScreen(MailItem.keyOf(home.id, "INBOX", 7), {}, { _, _, _ -> }, { _, _ -> }) }
        rule.waitUntil(5000) { rule.onAllNodesWithText("Unsubscribe").fetchSemanticsNodes().isNotEmpty() }
        save("unsubscribe")
        rule.onNodeWithText("Unsubscribe").performClick()
        rule.onNodeWithText("Onebox asks lists.example.com to take you off this list.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
    }

    private fun trust(n: Int) {
        Mail.prefs.trustedSenders.value.forEach { Mail.prefs.setTrusted(it, false) }
        (1..n).forEach { Mail.prefs.setTrusted("news$it@example.com", true) }
    }

    @Test fun allowedSendersTakeOneRowInSettings() {
        trust(30)
        draw("settings-images") { SettingsScreen({}, {}) }
        rule.onNodeWithText("news7@example.com").assertDoesNotExist()
        rule.onNodeWithText("Allowed senders").performScrollTo()
        save("settings-images")
        // Opened with a short list, which has no search: Robolectric never goes idle with any text field in a dialog.
        trust(5)
        rule.onNodeWithText("Allowed senders").performClick()
        rule.onNodeWithContentDescription("Remove news2@example.com").performClick()
        rule.onNodeWithText("news2@example.com").assertDoesNotExist()
        assertEquals(4, Mail.prefs.trustedSenders.value.size)
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Images always show for 4 senders").assertIsDisplayed()
        trust(0)
    }

    /** Outside its dialog, for the reason above. */
    @Test fun allowedSendersCanBeSearched() {
        trust(30)
        draw("allowed-senders", "light") { AllowedSenders() }
        rule.onNodeWithText("Find a sender").performTextInput("news7")
        rule.onNodeWithText("news10@example.com").assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove news7@example.com").performClick()
        rule.onNodeWithText("No sender matches.").assertIsDisplayed()
        trust(0)
    }

    @Test fun plainTextIsReadableInEveryMode() {
        val seen = mutableListOf<Pair<Int, Int>>()
        rule.setContent {
            listOf("light", "dark", "black").forEach { m ->
                OneboxTheme(mode = m) { seen += LocalContentColor.current.toArgb() to MaterialTheme.colorScheme.background.toArgb() }
            }
        }
        rule.runOnIdle { assertTrue(seen.size >= 3 && seen.all { (text, page) -> Palette.contrast(text, page) >= 4.5 }) }
    }
}
