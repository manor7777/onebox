package app.onebox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FeaturesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun mail(uid: Long, from: String = "Maya Chen", addr: String = "maya@example.com", subject: String = "Dinner", to: String = "") =
        MailItem("a", "INBOX", uid, from, addr, subject = subject, date = uid, seen = false, toAddrs = to)

    // ---- waiting actions

    private fun queue() = ActionQueue(File(tmp.root, "actions.json"))

    @Test fun waitingActionsShowInFreshLists() {
        val q = queue()
        q.add(mail(1).key, MailOp.Archive, mail(1), 0); q.add(mail(2).key, MailOp.Read, null, 0); q.add(mail(3).key, MailOp.Star, null, 0)
        val l = q.overlay(listOf(mail(1), mail(2), mail(3)))
        assertEquals(listOf(2L, 3L), l.map { it.uid })
        assertTrue(l[0].seen && !l[0].flagged && l[1].flagged)
    }

    @Test fun actionsSurviveARestart() {
        queue().add(mail(1).key, MailOp.Delete, mail(1), 0)
        assertEquals(listOf(MailOp.Delete), queue().due().map { it.op })
        assertEquals(mail(1), queue().due()[0].item)
    }

    @Test fun undoWorksUntilItIsCarriedOut() {
        val q = queue()
        val p = q.add(mail(1).key, MailOp.Archive, mail(1), 5000, now = 0)
        assertTrue(q.due(4999).isEmpty()); assertEquals(listOf(p), q.due(5000))
        assertTrue(q.undo(p)); assertFalse(q.begin(p)); assertEquals(1, q.overlay(listOf(mail(1))).size)
        val again = q.add(mail(1).key, MailOp.Archive, mail(1), 0)
        assertTrue(q.begin(again)); assertFalse(q.begin(again)); assertFalse(q.undo(again))
        q.postpone(again); assertTrue(q.undo(again))
    }

    @Test fun archivedMailStaysGoneButRefusedMailComesBack() {
        val q = queue()
        val p = q.add(mail(1).key, MailOp.Archive, mail(1), 0); q.begin(p); q.finish(p, ok = true)
        assertTrue(q.isEmpty()); assertTrue(q.overlay(listOf(mail(1))).isEmpty())
        val r = q.add(mail(2).key, MailOp.Delete, mail(2), 0); q.begin(r); q.finish(r, ok = false)
        assertEquals(1, q.overlay(listOf(mail(2))).size)
    }

    @Test fun theLastChoiceWins() {
        val q = queue()
        q.add("k", MailOp.Read, null, 0); q.add("k", MailOp.Star, null, 0); q.add("k", MailOp.Unread, null, 0)
        assertEquals(listOf(MailOp.Star, MailOp.Unread), q.due().map { it.op })
        q.add("k", MailOp.Archive, null, 0); q.add("k", MailOp.Delete, null, 0)
        assertEquals(listOf(MailOp.Star, MailOp.Unread, MailOp.Delete), q.due().map { it.op })
    }

    // ---- drafts

    @Test fun draftsAndTheirFilesSurviveARestart() {
        val s = DraftStore(tmp.root)
        val f = s.attach("one", "a.txt", "text/plain", 100, "hello".byteInputStream())!!
        s.save(SavedDraft("one", to = "maya@example.com", html = "<div>Hi</div>", files = listOf(f), updatedAt = 1)); s.save(SavedDraft("two", subject = "Later", updatedAt = 2))
        val again = DraftStore(tmp.root)
        assertEquals(listOf("two", "one"), again.all.value.map { it.id })
        assertEquals("hello", again.file("one", again.get("one")!!.files[0]).readText())
        again.delete("one")
        assertNull(again.get("one")); assertFalse(File(tmp.root, "one").exists())
    }

    @Test fun tooLargeAttachmentsLeaveNothingBehind() {
        assertNull(DraftStore(tmp.root).attach("one", "a", "b", 3, "hello".byteInputStream()))
        assertTrue(File(tmp.root, "one").listFiles()!!.isEmpty())
    }

    @Test fun anEmptyEditorIsABlankDraft() {
        assertTrue(SavedDraft("x", html = "<div><br></div>").isBlank)
        assertFalse(SavedDraft("x", html = "<div>Hi</div>").isBlank)
    }

    // ---- people and search

    @Test fun suggestsPeople() {
        val mail = listOf(mail(1), mail(2), mail(3, "Mayor's Office", "no-reply@mayor.example.com"), mail(4, "Jonas", "jonas@example.com", to = "me@example.com,maxine@example.com"))
        fun s(field: String, recent: List<String> = emptyList()) = People.suggest(field, recent, mail, setOf("me@example.com")).map { it.address }
        assertEquals(listOf("maya@example.com"), s("may"))
        assertEquals(listOf("maya@example.com"), s("chen")) // by surname
        assertEquals(listOf("maxine@example.com", "maya@example.com"), s("ma", recent = listOf("maxine@example.com")))
        assertEquals(emptyList<String>(), s("m")); assertEquals(emptyList<String>(), s("me@"))
        assertEquals(emptyList<String>(), s("maya@example.com, may"))
        assertEquals("jonas@example.com, maya@example.com, ", People.complete("jonas@example.com, may", "maya@example.com"))
        assertEquals("maya@example.com, ", People.complete("may", "maya@example.com"))
        assertTrue(Reply.invalidAddresses("maya@example.com, ").isEmpty())
    }

    @Test fun searchNeedsEveryWord() {
        assertTrue(MailSearch.matches(mail(1), MailSearch.words("dinner MAYA")))
        assertFalse(MailSearch.matches(mail(1), MailSearch.words("dinner jonas")))
        assertFalse(MailSearch.matches(mail(1), MailSearch.words("  ")))
        assertEquals(listOf(3L, 2L, 1L), MailSearch.merge(listOf(mail(1), mail(2)), listOf(mail(3), mail(2))).map { it.uid })
    }

    @Test fun aMessageInTwoFoldersIsFoundOnce() {
        val inbox = mail(1).copy(messageId = "<x>"); val all = inbox.copy(folder = "[Gmail]/All Mail", uid = 9)
        assertEquals(listOf(inbox, mail(2), mail(3)), MailSearch.unique(listOf(all, inbox, mail(2), mail(3))))
    }

    // ---- unsubscribe

    @Test fun readsUnsubscribeHeaders() {
        val u = Unsubscribe.parse("<mailto:leave@list.example.com?subject=stop%20123>,\r\n <https://example.com/u?a=1>", "List-Unsubscribe=One-Click")!!
        assertEquals("https://example.com/u?a=1", u.oneClick); assertEquals("leave@list.example.com", u.mail!!.to); assertEquals("stop 123", u.mail!!.subject)
        val page = Unsubscribe.parse("<http://example.com/u>", "List-Unsubscribe=One-Click")!!
        assertNull(page.oneClick); assertEquals("http://example.com/u", page.page) // one click needs https
        assertNull(Unsubscribe.parse("<https://example.com/u>", null)!!.oneClick)
        assertEquals("unsubscribe", Unsubscribe.parse("<mailto:leave@example.com>", null)!!.mail!!.subject)
        assertEquals("xBcc: a@b.co", Unsubscribe.parse("<mailto:leave@example.com?subject=x%0d%0aBcc:%20a@b.co>", null)!!.mail!!.subject)
        assertNull(Unsubscribe.parse(null, null)); assertNull(Unsubscribe.parse("<javascript:alert(1)>", null)); assertNull(Unsubscribe.parse("<mailto:nobody>", null))
    }
}
