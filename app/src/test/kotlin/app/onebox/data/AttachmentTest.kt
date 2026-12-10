package app.onebox.data

import app.onebox.mail.Imap
import app.onebox.mail.OutAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.MimeMessage

class AttachmentTest {
    private val acct = Account(id = "a", email = "me@example.org", imapHost = "imap.example.org", smtpHost = "smtp.example.org")

    private fun roundTrip(html: String?, files: List<OutAttachment>): MimeMessage {
        val msg = Imap.buildMessage(acct, "you@example.org", "", "Hi", "plain text", null, null, html, files)
        val out = ByteArrayOutputStream().also { msg.writeTo(it) }
        return MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(out.toByteArray()))
    }

    @Test fun plainMessageStaysSimple() {
        val b = Imap.body(roundTrip(null, emptyList()))
        assertEquals("plain text", b.text?.trim())
        assertNull(b.html)
        assertTrue(b.attachments.isEmpty())
    }

    @Test fun htmlAndAttachmentsSurviveASendAndRead() {
        val data = ByteArray(2000) { (it % 251).toByte() }
        val m = roundTrip("<div><b>bold</b></div>", listOf(OutAttachment("report é.pdf", "application/pdf", data), OutAttachment("note.txt", "text/plain", "hello".toByteArray())))
        val b = Imap.body(m)
        assertEquals("<div><b>bold</b></div>", b.html?.trim())
        assertEquals("plain text", b.text?.trim())
        assertEquals(listOf("report é.pdf", "note.txt"), b.attachments.map { it.name })
        assertEquals("application/pdf", b.attachments[0].mime)
        val back = Imap.partAt(m, b.attachments[0].path).inputStream.readBytes()
        assertTrue(data.contentEquals(back))
        assertEquals("hello", Imap.partAt(m, b.attachments[1].path).inputStream.readBytes().toString(Charsets.UTF_8))
    }

    @Test fun attachmentsWithoutHtml() {
        val b = Imap.body(roundTrip(null, listOf(OutAttachment("a.bin", "application/octet-stream", byteArrayOf(1, 2, 3)))))
        assertEquals("plain text", b.text?.trim())
        assertEquals(1, b.attachments.size)
    }

    @Test fun editorHtmlEscapesAndKeepsLines() {
        assertEquals("<div>a &lt;b&gt;</div><div><br></div><div>c</div>", TextUtil.plainToEditorHtml("a <b>\n\nc"))
    }
}
