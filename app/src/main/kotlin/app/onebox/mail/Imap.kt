package app.onebox.mail

import app.onebox.data.Account
import app.onebox.data.Attachment
import app.onebox.data.FolderInfo
import app.onebox.data.Folders
import app.onebox.data.MailItem
import app.onebox.data.TextUtil
import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import com.sun.mail.imap.IMAPStore
import java.io.InputStream
import java.util.Date
import java.util.Properties
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.search.AndTerm
import javax.mail.search.BodyTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.OrTerm
import javax.mail.search.RecipientStringTerm
import javax.mail.search.SubjectTerm
import javax.mail.util.ByteArrayDataSource
import javax.activation.DataHandler

/** Text of a message for the reader. */
data class Body(
    val html: String?, val text: String?, val attachments: List<Attachment>, val references: String = "",
    /** The List-Unsubscribe and List-Unsubscribe-Post headers ("" = the message has none, null = not looked up yet). */
    val unsubscribe: String? = null, val unsubscribePost: String = "",
) {
    /** The text part, unless it is markup junk some senders auto-generate (CSS, Outlook XML) or only says to look at the HTML: then the HTML as text. */
    val plain: String get() = text?.takeUnless { html != null && (TextUtil.looksLikeMarkup(it) || TextUtil.isStandIn(it)) }
        ?: html?.let(TextUtil::htmlToText)?.takeIf { it.isNotBlank() || text.isNullOrBlank() } ?: text.orEmpty()
}

/** A file to send with a message: its bytes are already read. */
class OutAttachment(val name: String, val mime: String, val bytes: ByteArray)

/** Thin, blocking wrappers over JavaMail. Call from a background thread. */
object Imap {
    init {
        // File names in mail are often RFC 2047 encoded; decode them when reading and encode non-ASCII ones when sending.
        System.setProperty("mail.mime.decodefilename", "true")
        System.setProperty("mail.mime.encodefilename", "true")
    }

    /**
     * Read timeout for the push connection. IDLE reads block on the socket, so this must be longer than [KEEPALIVE_MS]:
     * a keep-alive NOOP ends each IDLE well before the timeout would drop a healthy connection.
     */
    const val IDLE_TIMEOUT_MS = 12 * 60_000
    /** Re-issue IDLE this often. Servers drop IDLE after ~29 minutes and mobile NATs often forget idle sockets sooner. */
    const val KEEPALIVE_MS = 9 * 60_000L
    const val LIST_SIZE = 60

    private fun imapProps(a: Account, idle: Boolean) = Properties().apply {
        val p = if (a.imapSsl) "imaps" else "imap"
        put("mail.store.protocol", p)
        put("mail.$p.host", a.imapHost)
        put("mail.$p.port", a.imapPort.toString())
        put("mail.$p.connectiontimeout", "20000")
        put("mail.$p.timeout", if (idle) IDLE_TIMEOUT_MS.toString() else "60000")
        put("mail.$p.partialfetch", "true")
        put("mail.$p.fetchsize", "262144")
        // Reading a message never marks it read by itself; Onebox sets \Seen when you open it.
        put("mail.$p.peek", "true")
        put("mail.$p.ssl.checkserveridentity", "true")
        if (!a.imapSsl) { put("mail.imap.starttls.enable", "true"); put("mail.imap.starttls.required", "true") }
    }

    fun connect(a: Account, password: String, idle: Boolean = false): IMAPStore {
        val session = Session.getInstance(imapProps(a, idle))
        val store = session.getStore(if (a.imapSsl) "imaps" else "imap") as IMAPStore
        store.connect(a.imapHost, a.imapPort, a.username, password)
        return store
    }

    fun folders(store: IMAPStore): List<FolderInfo> {
        val out = ArrayList<FolderInfo>()
        for (f in store.defaultFolder.list("*")) {
            val imf = f as IMAPFolder
            val attrs = runCatching { imf.attributes.toList() }.getOrDefault(emptyList())
            if (attrs.any { it.equals("\\Noselect", true) || it.equals("\\NonExistent", true) }) continue
            val leaf = f.name
            val kind = Folders.kindOf(f.fullName, leaf, attrs)
            out += FolderInfo(f.fullName, Folders.label(kind, leaf), kind)
        }
        return Folders.sorted(out)
    }

    private val listProfile = FetchProfile().apply {
        add(FetchProfile.Item.ENVELOPE)
        add(FetchProfile.Item.FLAGS)
        add(UIDFolder.FetchProfileItem.UID)
    }

    /** The newest [count] messages of an open folder, newest first. */
    fun latest(folder: IMAPFolder, a: Account, count: Int = LIST_SIZE): List<MailItem> {
        val n = folder.messageCount
        if (n <= 0) return emptyList()
        val msgs = folder.getMessages(maxOf(1, n - count + 1), n)
        folder.fetch(msgs, listProfile)
        return msgs.mapNotNull { runCatching { item(a, folder, it as IMAPMessage) }.getOrNull() }.sortedByDescending { it.date }
    }

    fun item(a: Account, folder: IMAPFolder, m: IMAPMessage): MailItem {
        val from = m.from?.firstOrNull() as? InternetAddress
        val to = m.getRecipients(Message.RecipientType.TO)?.joinToString(", ") { (it as? InternetAddress)?.let { x -> x.personal ?: x.address } ?: it.toString() }.orEmpty()
        fun addrs(list: Array<out javax.mail.Address>?) = list?.mapNotNull { (it as? InternetAddress)?.address?.takeIf { x -> x.isNotBlank() } }?.joinToString(",").orEmpty()
        return MailItem(
            accountId = a.id, folder = folder.fullName, uid = folder.getUID(m),
            fromName = from?.personal?.takeIf { it.isNotBlank() } ?: from?.address ?: "(unknown sender)",
            fromAddr = from?.address.orEmpty(), to = to,
            subject = m.subject?.takeIf { it.isNotBlank() } ?: "(no subject)",
            date = (m.receivedDate ?: m.sentDate)?.time ?: 0L,
            seen = m.isSet(Flags.Flag.SEEN), flagged = m.isSet(Flags.Flag.FLAGGED),
            messageId = m.messageID,
            toAddrs = runCatching { addrs(m.getRecipients(Message.RecipientType.TO)) }.getOrDefault(""),
            ccAddrs = runCatching { addrs(m.getRecipients(Message.RecipientType.CC)) }.getOrDefault(""),
            replyTo = runCatching { addrs(m.replyTo).substringBefore(',') }.getOrDefault(""),
        )
    }

    /** Reads only the text parts; attachments are listed (name, size, type) but not downloaded until you open one. */
    fun body(m: Message): Body {
        var html: String? = null
        var text: String? = null
        val files = ArrayList<Attachment>()
        fun add(p: Part, path: String, fallback: String, mime: String) {
            val name = runCatching { p.fileName }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
            files += Attachment(name, runCatching { p.size.toLong() }.getOrDefault(-1L), mime, path)
        }
        fun mimeOf(p: Part) = runCatching { p.contentType.substringBefore(';').trim().lowercase() }.getOrNull().orEmpty().ifEmpty { "application/octet-stream" }
        fun walk(p: Part, depth: Int, path: String) {
            if (depth > 12) return
            val disposition = runCatching { p.disposition }.getOrNull()
            val isAttachment = Part.ATTACHMENT.equals(disposition, true) || (p.fileName != null && !p.isMimeType("text/*"))
            when {
                p.isMimeType("multipart/*") -> {
                    val mp = p.content as Multipart
                    for (i in 0 until mp.count) walk(mp.getBodyPart(i), depth + 1, if (path.isEmpty()) "$i" else "$path.$i")
                }
                isAttachment -> add(p, path, "Attachment", mimeOf(p))
                p.isMimeType("text/html") -> if (html == null) html = readText(p)
                p.isMimeType("text/plain") -> if (text == null) text = readText(p)
                p.isMimeType("message/rfc822") -> add(p, path, "Attached message.eml", "message/rfc822")
                else -> if (p.fileName != null) add(p, path, "Attachment", mimeOf(p))
            }
        }
        walk(m, 0, "")
        val refs = runCatching { m.getHeader("References")?.firstOrNull() }.getOrNull().orEmpty().trim()
        val (unsub, post) = runCatching { unsubscribeHeaders(m) }.getOrDefault(null to "")
        return Body(html, text, files, refs, unsub, post)
    }

    fun unsubscribeHeaders(m: Message): Pair<String, String> =
        m.getHeader("List-Unsubscribe")?.joinToString(",").orEmpty() to m.getHeader("List-Unsubscribe-Post")?.firstOrNull().orEmpty()

    /** The part of [m] at [path] (as in [Attachment.path]). */
    fun partAt(m: Part, path: String): Part {
        var p: Part = m
        if (path.isNotEmpty()) for (i in path.split('.')) p = (p.content as Multipart).getBodyPart(i.toInt())
        return p
    }

    /** Downloads one attachment of an open folder's message into [out]. */
    fun downloadAttachment(folder: IMAPFolder, uid: Long, att: Attachment, out: java.io.File) {
        val m = folder.getMessageByUID(uid) ?: throw MessagingException("This message is no longer on the server.")
        val part = partAt(m, att.path)
        val stream = if (att.mime == "message/rfc822") java.io.ByteArrayInputStream(java.io.ByteArrayOutputStream().also { part.writeTo(it) }.toByteArray()) else part.inputStream
        stream.use { input -> out.outputStream().use { input.copyTo(it) } }
    }

    private fun readText(p: Part): String = try {
        when (val c = p.content) {
            is String -> c
            is InputStream -> c.readBytes().toString(Charsets.UTF_8)
            else -> c.toString()
        }
    } catch (e: Exception) {
        // Unknown charset: show the bytes as UTF-8 rather than nothing.
        runCatching { p.inputStream.readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
    }

    private val structureProfile = FetchProfile().apply {
        add(FetchProfile.Item.CONTENT_INFO) // BODYSTRUCTURE: walking the parts then costs no round trip per part
        add(UIDFolder.FetchProfileItem.UID)
        for (h in listOf("References", "List-Unsubscribe", "List-Unsubscribe-Post")) add(h) // else a round trip each
    }

    /**
     * The newest [count] messages of an open folder in which every one of [words] appears in the sender, recipients, subject
     * or text. The server does the searching, so this finds mail that isn't on the phone.
     */
    fun search(folder: IMAPFolder, a: Account, words: List<String>, count: Int = LIST_SIZE): List<MailItem> {
        if (words.isEmpty() || folder.messageCount <= 0) return emptyList()
        val each = words.map { w ->
            OrTerm(arrayOf(FromStringTerm(w), RecipientStringTerm(Message.RecipientType.TO, w), SubjectTerm(w), BodyTerm(w)))
        }
        val hits = folder.search(if (each.size == 1) each[0] else AndTerm(each.toTypedArray()))
        val msgs = hits.sortedBy { it.messageNumber }.takeLast(count).toTypedArray()
        if (msgs.isEmpty()) return emptyList()
        folder.fetch(msgs, listProfile)
        return msgs.mapNotNull { runCatching { item(a, folder, it as IMAPMessage) }.getOrNull() }.sortedByDescending { it.date }
    }

    /** The newest [count] messages of an open folder from exactly [address]. */
    fun from(folder: IMAPFolder, a: Account, address: String, count: Int): List<MailItem> {
        if (address.isBlank() || folder.messageCount <= 0) return emptyList()
        // The server also finds addresses that only contain this one.
        val msgs = folder.search(FromStringTerm(address)).sortedBy { it.messageNumber }.takeLast(count).toTypedArray()
        if (msgs.isEmpty()) return emptyList()
        folder.fetch(msgs, listProfile)
        return msgs.mapNotNull { runCatching { item(a, folder, it as IMAPMessage) }.getOrNull() }.filter { it.fromAddr.equals(address, ignoreCase = true) }
    }

    /**
     * True if [e] means the server couldn't be reached (so trying again later makes sense), not that it said no.
     */
    fun isConnectionProblem(e: Throwable): Boolean {
        var c: Throwable? = e
        while (c != null) {
            if (c is AuthenticationFailedException) return false
            if (c is java.io.IOException || c is javax.mail.FolderClosedException || c is javax.mail.StoreClosedException) return true
            c = c.cause
        }
        return false
    }

    /**
     * The text of several messages of an open folder, by UID: the messages are looked up and their structure fetched in
     * one batch each, then only the text parts are downloaded. A UID that is gone or whose body fails to download or
     * parse maps to null, so the caller can remember it and not retry at once.
     */
    fun fetchBodies(folder: IMAPFolder, uids: List<Long>): Map<Long, Body?> {
        if (uids.isEmpty()) return emptyMap()
        val msgs = folder.getMessagesByUID(uids.toLongArray()).filterNotNull().toTypedArray<Message>()
        if (msgs.isNotEmpty()) runCatching { folder.fetch(msgs, structureProfile) }
        val byUid = msgs.associateBy { runCatching { folder.getUID(it) }.getOrDefault(-1L) }
        return uids.associateWith { uid -> byUid[uid]?.let { m -> runCatching { body(m) }.getOrNull() } }
    }

    fun move(folder: IMAPFolder, msgs: Array<Message>, dest: Folder) {
        val store = folder.store as IMAPStore
        if (store.hasCapability("MOVE")) folder.moveMessages(msgs, dest)
        else {
            folder.copyMessages(msgs, dest)
            folder.setFlags(msgs, Flags(Flags.Flag.DELETED), true)
            expunge(folder, msgs)
        }
    }

    /**
     * Puts [msgs] of a folder that holds everything (Gmail's All mail) in the [inbox] too. What is in the [archive] moves from there, so
     * it isn't in both.
     */
    fun alsoToInbox(all: IMAPFolder, msgs: Array<Message>, archive: IMAPFolder?, inbox: Folder) {
        val rest = msgs.toMutableList()
        if (archive != null && archive.exists()) {
            archive.open(Folder.READ_WRITE)
            try {
                for (m in msgs) {
                    val id = (m as IMAPMessage).messageID?.takeIf { it.isNotBlank() } ?: continue
                    val there = archive.search(javax.mail.search.MessageIDTerm(id))
                    if (there.isNotEmpty()) { move(archive, there, inbox); rest.remove(m) }
                }
            } finally { runCatching { archive.close(false) } }
        }
        if (rest.isNotEmpty()) all.copyMessages(rest.toTypedArray(), inbox)
    }

    /**
     * Permanently removes [msgs], which must already be flagged \Deleted. With UIDPLUS only they are expunged. Without
     * it a plain EXPUNGE would also remove anything another client flagged \Deleted, so that only happens when
     * [msgs] are the only flagged messages; otherwise they stay flagged (the next client to expunge removes them).
     */
    fun expunge(folder: IMAPFolder, msgs: Array<Message>) {
        val store = folder.store as IMAPStore
        if (store.hasCapability("UIDPLUS")) { folder.expunge(msgs); return }
        val flagged = folder.search(javax.mail.search.FlagTerm(Flags(Flags.Flag.DELETED), true))
        val mine = msgs.map { it.messageNumber }.toSet()
        if (flagged.all { it.messageNumber in mine }) folder.expunge()
    }

    private fun smtpProps(a: Account) = Properties().apply {
        val p = if (a.smtpSsl) "smtps" else "smtp"
        put("mail.$p.host", a.smtpHost)
        put("mail.$p.port", a.smtpPort.toString())
        put("mail.$p.auth", "true")
        put("mail.$p.connectiontimeout", "20000")
        put("mail.$p.timeout", "60000")
        put("mail.$p.ssl.checkserveridentity", "true")
        if (!a.smtpSsl) { put("mail.smtp.starttls.enable", "true"); put("mail.smtp.starttls.required", "true") }
    }

    /** Signs in to SMTP and disconnects: checks the account can send. */
    fun checkSmtp(a: Account, password: String) {
        val session = Session.getInstance(smtpProps(a))
        session.getTransport(if (a.smtpSsl) "smtps" else "smtp").apply { connect(a.smtpHost, a.smtpPort, a.username, password); close() }
    }

    /**
     * The message to send. Plain [text] only, or with [html] as the alternative (multipart/alternative, plain text first),
     * and with [attachments] the whole thing wrapped in multipart/mixed.
     */
    fun buildMessage(
        a: Account, to: String, cc: String, subject: String, text: String, inReplyTo: String?, references: String? = null,
        html: String? = null, attachments: List<OutAttachment> = emptyList(),
    ): MimeMessage {
        val session = Session.getInstance(smtpProps(a))
        return MimeMessage(session).apply {
            setFrom(if (a.name.isNotBlank()) InternetAddress(a.email, a.name, "UTF-8") else InternetAddress(a.email))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, false))
            if (cc.isNotBlank()) setRecipients(Message.RecipientType.CC, InternetAddress.parse(cc, false))
            setSubject(subject, "UTF-8")
            if (html == null && attachments.isEmpty()) setText(text, "UTF-8")
            else {
                val textPart = MimeBodyPart().apply { setText(text, "UTF-8") }
                val content: MimeMultipart = if (html == null) MimeMultipart("mixed").apply { addBodyPart(textPart) } else {
                    val alt = MimeMultipart("alternative").apply {
                        addBodyPart(textPart)
                        addBodyPart(MimeBodyPart().apply { setContent(html, "text/html; charset=UTF-8") })
                    }
                    if (attachments.isEmpty()) alt else MimeMultipart("mixed").apply {
                        addBodyPart(MimeBodyPart().apply { setContent(alt) })
                    }
                }
                for (f in attachments) content.addBodyPart(MimeBodyPart().apply {
                    dataHandler = DataHandler(ByteArrayDataSource(f.bytes, f.mime.ifBlank { "application/octet-stream" }))
                    fileName = f.name
                    disposition = Part.ATTACHMENT
                })
                setContent(content)
            }
            sentDate = Date()
            if (!inReplyTo.isNullOrBlank()) { setHeader("In-Reply-To", inReplyTo); setHeader("References", references?.takeIf { it.isNotBlank() } ?: inReplyTo) }
            saveChanges()
        }
    }

    fun send(a: Account, password: String, msg: MimeMessage) {
        val t = Session.getInstance(smtpProps(a)).getTransport(if (a.smtpSsl) "smtps" else "smtp")
        t.connect(a.smtpHost, a.smtpPort, a.username, password)
        try { t.sendMessage(msg, msg.allRecipients) } finally { runCatching { t.close() } }
    }

    /** A sentence a person can act on, for errors shown in the app. */
    fun friendly(e: Throwable): String {
        var c: Throwable? = e
        while (c != null) {
            when (c) {
                is AuthenticationFailedException -> return "Wrong email or app password. Use an app password, not your normal password" +
                    (c.message?.takeIf { it.isNotBlank() }?.let { " (server said: ${it.trim().take(120)})" } ?: "") + "."
                is java.net.UnknownHostException -> return "Can't find the server ${c.message ?: ""}. Check the server name and your connection."
                is java.net.SocketTimeoutException -> return "The server took too long to answer."
                is java.net.ConnectException -> return "Can't connect to the server. Check the server and port."
                is javax.net.ssl.SSLException -> return "Secure connection failed (${c.message?.take(80)})."
            }
            c = c.cause
        }
        return (e as? MessagingException)?.message?.take(160) ?: e.message?.take(160) ?: e.javaClass.simpleName
    }
}
