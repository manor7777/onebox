package app.onebox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class LogicTest {
    @Test fun detectsProvidersByDomain() {
        assertEquals("gmail", Providers.detect("me@gmail.com").id)
        assertEquals("gmail", Providers.detect("Me@GoogleMail.com").id)
        assertEquals("icloud", Providers.detect("x@me.com").id)
        assertEquals("yahoo", Providers.detect("x@yahoo.co.uk").id)
        assertEquals("other", Providers.detect("x@example.org").id)
        assertEquals("imap.example.org" to "smtp.example.org", Providers.guessHosts("x@Example.org"))
    }

    @Test fun everyPresetButOtherHasServersAndALink() {
        Providers.all.filter { it.id != "other" }.forEach {
            assertTrue(it.label, it.imapHost.isNotBlank() && it.smtpHost.isNotBlank() && it.appPasswordUrl!!.startsWith("https://"))
        }
    }

    @Test fun folderKinds() {
        assertEquals(FolderKind.Inbox, Folders.kindOf("INBOX", "INBOX", emptyList()))
        assertEquals(FolderKind.Sent, Folders.kindOf("[Gmail]/Sent Mail", "Sent Mail", listOf("\\HasNoChildren", "\\Sent")))
        assertEquals(FolderKind.All, Folders.kindOf("[Gmail]/All Mail", "All Mail", listOf("\\All")))
        assertEquals(FolderKind.Trash, Folders.kindOf("Deleted Items", "Deleted Items", emptyList()))
        assertEquals(FolderKind.Other, Folders.kindOf("Receipts", "Receipts", emptyList()))
        // Spam is often called junk (Outlook, iCloud) or bulk (Yahoo).
        assertEquals(FolderKind.Spam, Folders.kindOf("Junk", "Junk", emptyList()))
        assertEquals(FolderKind.Spam, Folders.kindOf("Junk Email", "Junk Email", emptyList()))
        assertEquals(FolderKind.Spam, Folders.kindOf("Bulk", "Bulk", emptyList()))
        assertEquals(FolderKind.Spam, Folders.kindOf("Weird", "Weird", listOf("\\Junk")))
        val sorted = Folders.sorted(listOf(FolderInfo("b", "Zeta", FolderKind.Other), FolderInfo("t", "Trash", FolderKind.Trash), FolderInfo("s", "Sent", FolderKind.Sent)))
        assertEquals(listOf("Sent", "Trash", "Zeta"), sorted.map { it.label })
    }

    @Test fun keysRoundTrip() {
        val k = MailItem.keyOf("acc-1", "[Gmail]/All Mail", 42)
        assertEquals(Triple("acc-1", "[Gmail]/All Mail", 42L), MailItem.parseKey(k))
    }

    @Test fun accountsGetDistinctColoursAndTags() {
        val c1 = Account.nextColor(emptyList())
        val c2 = Account.nextColor(listOf(c1))
        assertNotEquals(c1, c2)
        val a = Account(id = "1", email = "jo@work.com", imapHost = "i", smtpHost = "s")
        assertEquals("jo", a.tag)
        assertEquals("Work", a.copy(nickname = " Work ").tag)
    }

    @Test fun htmlBecomesText() {
        val t = TextUtil.htmlToText("<html><head><style>p{}</style></head><body><p>Hi&nbsp;there &amp; you</p><p>Line&#8217;2</p></body></html>")
        assertEquals("Hi there & you\nLine’2", t)
    }

    @Test fun snippetDropsQuotes() {
        val s = TextUtil.snippet("Sounds good!\n\nOn Mon, 1 Dec 2026 at 10:00, Sam wrote:\n> earlier text")
        assertEquals("Sounds good!", s)
    }

    @Test fun listDates() {
        val z = ZoneId.of("Europe/London")
        val now = ZonedDateTime.of(2026, 12, 9, 15, 0, 0, 0, z).toInstant().toEpochMilli()
        val earlierToday = ZonedDateTime.of(2026, 12, 9, 9, 5, 0, 0, z).toInstant().toEpochMilli()
        val thisYear = ZonedDateTime.of(2026, 3, 2, 9, 5, 0, 0, z).toInstant().toEpochMilli()
        assertTrue(TextUtil.listDate(earlierToday, now, z, Locale.UK).startsWith("09:05"))
        assertEquals("2 Mar", TextUtil.listDate(thisYear, now, z, Locale.UK))
    }

    @Test fun subjects() {
        assertEquals("Re: Hello", TextUtil.replySubject("Hello"))
        assertEquals("RE: Hello", TextUtil.replySubject("RE: Hello"))
        assertEquals("Fwd: Hello", TextUtil.forwardSubject("Hello"))
    }

    @Test fun stripsDarkModeDeclarations() {
        val html = "<head><meta name=\"color-scheme\" content=\"light dark\"><meta name='supported-color-schemes' content='light dark'>" +
            "<style>:root{color-scheme: light dark; supported-color-schemes: light dark;} p{color:red}</style></head><p style=\"color-scheme:light\">Hi</p>"
        val out = TextUtil.stripColorScheme(html)
        assertTrue(out, !out.contains("color-scheme", ignoreCase = true))
        assertTrue(out.contains("p{color:red}") && out.contains(">Hi</p>"))
    }

    @Test fun bodyCacheRoundTripsTrimsAndForgetsAccounts() {
        val dir = kotlin.io.path.createTempDirectory("bodies").toFile()
        val c = app.onebox.data.BodyCache(dir)
        assertNull(c.get("acc1", "k1"))
        c.put("acc1", "k1", app.onebox.mail.Body("<p>Hi</p>", null, listOf(Attachment("a.pdf", 10L, "application/pdf", "1"))))
        c.put("acc2", "k1", app.onebox.mail.Body(null, "plain", emptyList()))
        val b = c.get("acc1", "k1")!!
        assertEquals("<p>Hi</p>", b.html); assertEquals(listOf("a.pdf"), b.attachments.map { it.name })
        assertEquals("plain", c.get("acc2", "k1")!!.text)
        assertEquals(2, c.count())
        c.removeAccount("acc1")
        assertFalse(c.has("acc1", "k1")); assertTrue(c.has("acc2", "k1"))
        for (i in 0 until 5) c.put("acc2", "m$i", app.onebox.mail.Body(null, "x$i", emptyList()))
        c.trim(3); assertEquals(3, c.count())
        c.clear(); assertEquals(0, c.count())
        dir.deleteRecursively()
    }

    private fun item(from: String = "ann@x.org", to: String = "", cc: String = "", replyTo: String = "") =
        MailItem("a", "INBOX", 1, "Ann", from, to = "names only", subject = "s", date = 0, seen = false, toAddrs = to, ccAddrs = cc, replyTo = replyTo)

    @Test fun replyGoesToReplyToElseSender() {
        assertEquals("ann@x.org", Reply.recipient(item()))
        assertEquals("list@x.org", Reply.recipient(item(replyTo = "list@x.org")))
    }

    @Test fun replyAllDropsYouTheSenderAndDuplicates() {
        val m = item(to = "me@y.org,bob@z.org", cc = "Bob@z.org,ann@x.org,cy@z.org")
        assertEquals(listOf("bob@z.org", "cy@z.org"), Reply.allCc(m, listOf("ME@y.org")))
        assertTrue(Reply.allCc(item(to = "me@y.org"), listOf("me@y.org")).isEmpty())
        // With a Reply-To the sender is an ordinary other recipient.
        assertEquals(listOf("ann@x.org"), Reply.allCc(item(to = "me@y.org,ann@x.org", replyTo = "list@x.org"), listOf("me@y.org")))
    }

    @Test fun referencesKeepThreadRootAndNewestIds() {
        assertEquals("<a> <b>", Reply.references("<a>", "<b>"))
        assertEquals("<b>", Reply.references(null, "<b>"))
        assertNull(Reply.references("", null))
        val many = (1..15).joinToString(" ") { "<$it>" }
        assertEquals("<1> <8> <9> <10> <11> <12> <13> <14> <15> <new>", Reply.references(many, "<new>"))
    }

    @Test fun invalidAddressesAreFound() {
        assertTrue(Reply.invalidAddresses("a@b.co, Ann <c@d.org>").isEmpty())
        assertEquals(listOf("nope", "x@y"), Reply.invalidAddresses("a@b.co, nope, x@y"))
    }

    @Test fun mailtoLinksAreDecodedOnce() {
        val d = Mailto.parse("a%40b.org?cc=c@d.org&subject=Tom%20%26%20Jerry%3F&body=100%25%0Asecond+line")
        assertEquals("a@b.org", d.to)
        assertEquals("c@d.org", d.cc)
        assertEquals("Tom & Jerry?", d.subject)
        assertEquals("100%\nsecond+line", d.body)
        assertEquals("a@b.org,c@d.org", Mailto.parse("a@b.org?to=c@d.org").to)
        assertEquals("", Mailto.parse("").to)
    }

    @Test fun updateCheckerOnlyTrustsThisReposReleases() {
        fun json(url: String) = """{"tag_name":"v0.1.9","html_url":"https://github.com/${app.onebox.update.UpdateChecker.REPO}/releases/tag/v0.1.9","assets":[{"name":"o.apk","browser_download_url":"$url"}]}"""
        val ok = app.onebox.update.UpdateChecker.parse(json("https://github.com/${app.onebox.update.UpdateChecker.REPO}/releases/download/v0.1.9/o.apk"))
        assertEquals(9L, ok?.versionCode)
        assertNull(app.onebox.update.UpdateChecker.parse(json("https://evil.example/o.apk")))
    }

    @Test fun junkTextPartFallsBackToHtml() {
        val junk = "96 html, body { font-family:Helvetica, Arial, sans-serif !important; } table, td { font-family: Arial !important; }\nHave 50% off"
        assertTrue(TextUtil.looksLikeMarkup(junk))
        assertFalse(TextUtil.looksLikeMarkup("Hi Sam,\nSee you at 7 {maybe}.\nThanks"))
        val html = "<html><head><!--[if gte mso 9]><xml><o:PixelsPerInch>96</o:PixelsPerInch></xml><![endif]-->" +
            "<style>html, body { font-family:Helvetica; }</style></head><body><p>Your order is on its way</p></body></html>"
        assertEquals("Your order is on its way", TextUtil.htmlToText(html))
        assertEquals("Your order is on its way", TextUtil.htmlToText("<style>p{color:red} <body><p>Your order is on its way</p></body>"))
    }

    @Test fun previewDropsEntityAndInvisibleFiller() {
        val text = "Football's on the menu.\u200C\u00A0\u034F\u2007 &shy; &shy; &#847; &zwnj; &shy; Kick off the weekend with 2-for-1"
        assertEquals("Football's on the menu. Kick off the weekend with 2-for-1", TextUtil.snippet(text))
        assertEquals("Fish & chips £5 é", TextUtil.htmlToText("<p>Fish &amp; chips &pound;5 &#xE9;&shy;</p>"))
        assertEquals("a &lt; b &unknown;", TextUtil.decodeEntities("a &amp;lt; b &unknown;"))
    }

    @Test fun newMailIsCountedPerFolder() {
        fun m(account: String, uid: Long, seen: Boolean = false) =
            MailItem(account, "INBOX", uid, "A", "a@example.com", subject = "s", date = 0, seen = seen)
        val before = listOf(m("a", 10), m("b", 500))
        assertEquals(0, MailItem.newSince(before, before))
        // One new for a; b's older mail slid into the list, and its newest is already read.
        assertEquals(1, MailItem.newSince(before, before + m("a", 11) + m("b", 499) + m("b", 501, seen = true)))
        assertEquals(1, MailItem.newSince(emptyList(), listOf(m("a", 1))))
    }
}
