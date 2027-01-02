package app.onebox.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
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

    private fun save(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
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
        rule.onNodeWithText("Allowed senders").performClick()
        rule.onNodeWithContentDescription("Remove news10@example.com").performClick()
        rule.onNodeWithText("news10@example.com").assertDoesNotExist()
        assertEquals(29, Mail.prefs.trustedSenders.value.size)
        rule.onNodeWithText("Done").performClick()
        rule.onNodeWithText("Images always show for 29 senders").assertIsDisplayed()
        trust(0)
    }

    /** Outside its dialog: Robolectric never goes idle once a text field inside a dialog has the focus. */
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
