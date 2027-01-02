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

    @Test fun manyAreUndoneTogetherOrNotAtAll() {
        val q = queue()
        val ps = q.addAll((1L..3L).associate { mail(it).key to mail(it) }, MailOp.Archive, 0)
        assertEquals(3, queue().due().size)
        q.begin(ps[1]); assertFalse(q.undo(ps)); q.postpone(ps[1])
        assertTrue(q.undo(ps)); assertTrue(q.isEmpty())
    }

    // ---- login codes and trackers

    @Test fun findsLoginCodes() {
        fun f(s: String, t: String = "") = Codes.find(s, t)
        assertEquals("482913", f("Your verification code", "Hi Sam,\n\nUse the code below to sign in:\n\n482913\n\nIt expires in 10 minutes. © 2026 Example, 12345 Main Street"))
        assertEquals("482913", f("482913 is your Example code")); assertEquals("482913", f("G-482913 is your Google verification code"))
        assertEquals("123456", f("Sign in", "Your security code is 123 456.")); assertEquals("7401", f("Login", "Your one-time passcode: 7401"))
        assertEquals("AB12CD", f("Your login code", "Enter this code: AB12CD")); assertEquals("2048", f("Your PIN", "Your code is 2048"))
    }

    @Test fun offersNoCodeWhereThereIsNone() {
        fun f(s: String, t: String = "") = assertNull(Codes.find(s, t))
        f("Dinner on Friday?", "Table for 4 at 1930, call 020 7946 0958"); f("20% off", "Use promo code SAVE20 before 2027"); f("Your order 4829131", "Order number 4829131, total £1204")
        f("New sign-in to your account", "We noticed a sign-in on 2026-12-31 from 10.0.0.1. If this was you, ignore this."); f("Your discount code is 123456")
        f("Meeting notes", "The code review is on 2027. Ask for 12345678 later."); f("Security alert", "Your verification code was used. https://example.com/verify?code=482913")
    }

    @Test fun countsAndRemovesTrackers() {
        val html = "<p>Hi</p><img src=\"https://example.com/photo.jpg\" width=\"600\"><img width=1 height=1 src='https://t.example.com/o?id=1'>" +
            "<img src=\"https://x.example.com/a.gif\" style=\"width:1px;height:1px\"><img src=\"https://shop.list-manage.com/track/open.php?u=1\">" +
            "<img src=\"https://example.com/img/spacer.gif\" width=\"1\" height=\"1\"><img src=\"cid:logo\" width=\"1\" height=\"1\"><img src=\"https://example.com/line.png\" width=\"1\" height=\"40\">" +
            "<img src=\"https://example.com/b.png\" style=\"max-width:1px\" width=\"200\" height=\"2\">"
        val r = Trackers.strip(html)
        assertEquals(3, r.count)
        assertTrue("photo.jpg" in r.html && "spacer.gif" in r.html && "line.png" in r.html && "b.png" in r.html && "t.example.com" !in r.html)
        assertEquals(0, Trackers.strip("<p>No images</p>").count)
    }

    @Test fun standInTextGivesWayToTheRealMail() {
        fun plain(text: String, html: String? = "<p>Thank you for your purchase.</p>") = app.onebox.mail.Body(html, text, emptyList()).plain
        val epic = "Subject Line: Your Epic Games Receipt\n\nIt looks like your email client might not support HTML formatted email. Try opening this email in another email client. Or, open the following link: https://example.com/r"
        for (t in listOf(epic, "Your mail reader does not support HTML.", "This message requires an HTML-capable email reader", "To view this email, please use an HTML compatible email viewer!",
            "If you are having trouble viewing this HTML message, click here", "View this email in your browser\nhttps://example.com/very/long/link")) assertEquals(t, "Thank you for your purchase.", plain(t))
        assertEquals(epic, plain(epic, html = null)); assertEquals(epic, plain(epic, html = "<img src='x'>"))
        // Real text stays as it was.
        for (t in listOf("Hi Sam, can you not read my email? Let me know.", "The new email client is great, I can't wait to show you.", "View in browser: https://example.com\n" + "This week we look at maps and tides. ".repeat(10), "Please use the HTML template I sent."))
            assertEquals(t, plain(t))
    }

    @Test fun quietBySubjectLeavesTheRestLoud() {
        val rules = setOf(Quiet.rule(" Status@Example.com ", "  Maintenance   in progress ")!!)
        fun q(from: String, subject: String) = Quiet.isQuiet(from, subject, setOf("loud@example.com"), rules)
        assertTrue(q("status@example.com", "[EU] MAINTENANCE in  progress: 4 Jan")); assertTrue(q("loud@example.com", "Anything"))
        assertFalse(q("status@example.com", "You logged in on another device")); assertFalse(q("status@example.com", "Maintenance is in progress")); assertFalse(q("other@example.com", "Maintenance in progress"))
        assertNull(Quiet.rule("a@b.c", " a ")); assertNull(Quiet.rule("", "words")); assertEquals("status@example.com", Quiet.senderOf(rules.first()))
        for ((s, w) in listOf("Maintenance in Progress" to "Maintenance in Progress", "Ticket #4821: Maintenance in progress" to "Maintenance in progress", "Re: Your order 12-55 has shipped" to "has shipped", "482913" to "482913", "" to ""))
            assertEquals(w, Quiet.suggest(s))
    }

    @Test fun findsTheArchiveFolder() {
        fun f(n: String) = FolderInfo(n, n, FolderKind.Archive)
        assertEquals("INBOX.Archive", Folders.archive(listOf(f("INBOX.Work.Archive"), f("INBOX.Archive")), gmail = false)?.fullName)
        assertEquals("Archive", Folders.archive(listOf(f("A/Archive"), f("Archive")), gmail = true)?.fullName); assertNull(Folders.archive(listOf(f("A/Archive")), gmail = true))
        assertEquals(FolderKind.Archive, FolderRef.unifiedArchive.unifiedKind); assertEquals(FolderKind.Spam, FolderRef.unifiedSpam.unifiedKind); assertNull(FolderRef("a", "archive", "").unifiedKind)
        // All mail keeps what also goes to the inbox.
        val q = queue(); q.finish(q.add(mail(1).key, MailOp.AlsoInbox, mail(1), 0), ok = true); q.add(mail(2).key, MailOp.AlsoInbox, mail(2), 0)
        assertEquals(2, q.overlay(listOf(mail(1), mail(2))).size)
    }

    @Test fun longLinksCanBreak() {
        fun b(s: String) = MailHtml.fit(s)
        val url = "https://www.example.com/dp/B0H7?a=maas_adg_58EACC0C89857177A47356B0D29AA391_abs&amp;ref_=aa"
        val out = b("<td><a title='x > y' href=\"$url\">$url</a></td>")
        assertTrue(out.startsWith("<td><a title='x > y' href=\"$url\">https://<wbr>")); assertEquals(url, out.substringAfter("$url\">").substringBefore("</a>").replace("<wbr>", ""))
        assertTrue(out.substringAfter("$url\">").split("<wbr>", "</a>").dropLast(1).all { it.replace("&amp;", "&").length <= 24 } && "&amp;" in out)
        assertEquals("<img data-small src='https://e.com/a?width=900' width=\"48\">", b("<img src='https://e.com/a?width=900' width=\"48\">"))
        for (big in listOf("<img width=600>", "<img width='100%'>", "<img style=\"max-width:40px\">", "<img src='a?width=40'>")) assertEquals(big, b(big))
        val rules = ".averyveryverylongselectorname{background:url(https://example.com/a/b/c/d/e/f)}"
        for (same in listOf("<style>$rules</style>ok", "<!--[if mso]><p>$rules</p><![endif]-->ok", "<p>An ordinary line, with words.</p>", "1 < 2 and 3 > 2", "<p", "<style>$rules", "", "\uD83D\uDE00 caf\u00e9")) assertEquals(same, b(same))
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
