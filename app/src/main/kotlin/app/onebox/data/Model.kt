package app.onebox.data

import kotlinx.serialization.Serializable

/** One mail account. The password (an app password) is stored separately, encrypted with the Android Keystore. */
@Serializable
data class Account(
    val id: String,
    val email: String,
    val name: String = "",
    /** IMAP/SMTP user name; almost always the email address. */
    val username: String = email,
    val imapHost: String,
    val imapPort: Int = 993,
    /** true = implicit TLS (port 993); false = STARTTLS (port 143). */
    val imapSsl: Boolean = true,
    val smtpHost: String,
    val smtpPort: Int = 465,
    /** true = implicit TLS (port 465); false = STARTTLS (port 587). */
    val smtpSsl: Boolean = true,
    /** ARGB colour that marks this account's mail in the unified inbox. */
    val color: Long = 0xFF5B5FE0,
    /** Short name shown on each message in the unified inbox ("Work", "Personal"); blank = the address. */
    val nickname: String = "",
) {
    val isGmail get() = imapHost.equals("imap.gmail.com", ignoreCase = true)
    /** The server saves sent mail in Sent itself, so Onebox mustn't append a copy (see [Provider.savesSent]). */
    val serverSavesSent get() = isGmail || Providers.of(this).savesSent
    /** What the inbox tag says: the nickname, else the part of the address before the @. */
    val tag get() = nickname.trim().ifEmpty { email.substringBefore('@') }

    companion object {
        /** Distinct colours handed out in order, so two accounts never look alike. */
        val palette = listOf(0xFF4F6BED, 0xFFE8603C, 0xFF2BA673, 0xFFB44FD8, 0xFFE0A21B, 0xFF1F9BC2, 0xFFD6457A, 0xFF7A8B99)
        fun nextColor(used: List<Long>): Long = palette.firstOrNull { it !in used } ?: palette[used.size % palette.size]
    }
}

/** A message header as shown in a list. [snippet] is null until the text has been read once ("" = no text). */
@Serializable
data class MailItem(
    val accountId: String,
    val folder: String,
    val uid: Long,
    val fromName: String,
    val fromAddr: String,
    val to: String = "",
    val subject: String,
    val date: Long,
    val seen: Boolean,
    val flagged: Boolean = false,
    val snippet: String? = null,
    val messageId: String? = null,
    /** Plain addresses (comma separated) of the To and Cc recipients, and of the Reply-To, for Reply and Reply all. */
    val toAddrs: String = "",
    val ccAddrs: String = "",
    val replyTo: String = "",
) {
    val key get() = keyOf(accountId, folder, uid)

    companion object {
        fun keyOf(accountId: String, folder: String, uid: Long) = "$accountId\u0001$folder\u0001$uid"

        /** Unread mail in [after] that arrived later than anything [before] had from the same folder. (Older mail can slide into a list as others leave it.) */
        fun newSince(before: List<MailItem>, after: List<MailItem>): Int {
            val top = before.groupBy { it.accountId to it.folder }.mapValues { (_, l) -> l.maxOf { it.uid } }
            return after.count { !it.seen && it.uid > (top[it.accountId to it.folder] ?: 0L) }
        }

        fun parseKey(key: String): Triple<String, String, Long>? {
            val p = key.split('\u0001')
            if (p.size != 3) return null
            return Triple(p[0], p[1], p[2].toLongOrNull() ?: return null)
        }
    }
}

/** A file attached to a received or sent message. [path] says where it sits in the message ("1.2" = second part of the first part). */
@Serializable
data class Attachment(val name: String, val size: Long, val mime: String, val path: String)

enum class FolderKind { Inbox, Starred, Sent, Drafts, Archive, All, Spam, Trash, Other }

@Serializable
data class FolderInfo(val fullName: String, val label: String, val kind: FolderKind)

/** Which list the main screen shows: null in the UI means the unified inbox. */
data class FolderRef(val accountId: String, val fullName: String, val label: String) {
    val key get() = "$accountId\u0001$fullName"
    /** The same folder of every account merged into one list: [unifiedKind] says which. */
    val isUnified get() = accountId == UNIFIED
    val unifiedKind get() = when { !isUnified -> null; fullName == unifiedSpam.fullName -> FolderKind.Spam; else -> FolderKind.Archive }

    companion object {
        const val UNIFIED = "*"
        val unifiedSpam = FolderRef(UNIFIED, "spam", "Spam")
        val unifiedArchive = FolderRef(UNIFIED, "archive", "Archive")
        fun unified(kind: FolderKind?) = when (kind) { FolderKind.Spam -> unifiedSpam; FolderKind.Archive -> unifiedArchive; else -> null }
    }
}

/** The highest UID already seen in an account's inbox, so only mail that arrives later is notified. */
@Serializable
data class Baseline(val uidValidity: Long, val maxUid: Long)

sealed interface PushStatus {
    data object Connecting : PushStatus
    data object Live : PushStatus
    /** The server has no IDLE: checked every couple of minutes instead. */
    data object Polling : PushStatus
    data object Offline : PushStatus
    data object Off : PushStatus
    data class Error(val message: String) : PushStatus
}

/** Folder kind from IMAP special-use attributes (RFC 6154), falling back to common folder names. */
object Folders {
    fun kindOf(fullName: String, leaf: String, attributes: List<String>): FolderKind {
        if (fullName.equals("INBOX", ignoreCase = true)) return FolderKind.Inbox
        val attrs = attributes.map { it.lowercase() }
        when {
            "\\sent" in attrs -> return FolderKind.Sent
            "\\drafts" in attrs -> return FolderKind.Drafts
            "\\trash" in attrs -> return FolderKind.Trash
            "\\junk" in attrs -> return FolderKind.Spam
            "\\archive" in attrs -> return FolderKind.Archive
            "\\all" in attrs -> return FolderKind.All
            "\\flagged" in attrs -> return FolderKind.Starred
        }
        return when (leaf.lowercase()) {
            "sent", "sent items", "sent messages", "sent mail" -> FolderKind.Sent
            "drafts", "draft" -> FolderKind.Drafts
            "trash", "deleted items", "deleted messages", "bin", "deleted" -> FolderKind.Trash
            "junk", "spam", "junk e-mail", "junk email", "junk mail", "spam mail", "bulk mail", "bulk" -> FolderKind.Spam
            "archive", "archives" -> FolderKind.Archive
            "all mail" -> FolderKind.All
            "starred", "flagged" -> FolderKind.Starred
            else -> FolderKind.Other
        }
    }

    /**
     * The folder archived mail goes to, if there is one: the one nearest the top, as a folder of yours may have an "Archive" inside.
     * On Gmail, where a folder is a label, only a label of its own counts.
     */
    fun archive(list: List<FolderInfo>, gmail: Boolean): FolderInfo? =
        list.filter { it.kind == FolderKind.Archive && !(gmail && '/' in it.fullName) }.minByOrNull { it.fullName.length }

    fun label(kind: FolderKind, leaf: String) = when (kind) {
        FolderKind.Inbox -> "Inbox"
        FolderKind.Starred -> "Starred"
        FolderKind.Sent -> "Sent"
        FolderKind.Drafts -> "Drafts"
        FolderKind.Archive -> "Archive"
        FolderKind.All -> "All mail"
        FolderKind.Spam -> "Spam"
        FolderKind.Trash -> "Trash"
        FolderKind.Other -> leaf
    }

    /** Drawer order: the well-known folders first, then the rest alphabetically. */
    fun sorted(list: List<FolderInfo>): List<FolderInfo> =
        list.sortedWith(compareBy<FolderInfo> { it.kind.ordinal }.thenBy { it.label.lowercase() })
}
