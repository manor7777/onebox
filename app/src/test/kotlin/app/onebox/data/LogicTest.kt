package app.onebox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
}
