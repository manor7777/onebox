package app.onebox.data

import java.net.URLDecoder

/** Who a reply goes to, and the headers that keep it in its thread. Plain JVM code (unit-tested). */
object Reply {
    /** Reply goes to the Reply-To address when the sender set one (mailing lists, support desks), else the sender. */
    fun recipient(item: MailItem): String = item.replyTo.ifBlank { item.fromAddr }

    private fun split(s: String) = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Everyone else on the message: its To and Cc, minus you and minus the person the reply already goes to. */
    fun allCc(item: MailItem, myAddresses: Collection<String>): List<String> {
        val skip = (myAddresses.map { it.trim().lowercase() } + recipient(item).trim().lowercase()).toSet()
        val seen = HashSet<String>()
        return (split(item.toAddrs) + split(item.ccAddrs)).filter { it.lowercase() !in skip && seen.add(it.lowercase()) }
    }

    /** The References header for a reply: the parent's own References, then the parent's Message-ID. */
    fun references(parentRefs: String?, parentId: String?): String? {
        val ids = (parentRefs.orEmpty().split(Regex("\\s+")) + parentId.orEmpty().trim()).filter { it.isNotEmpty() }.distinct()
        // Keep the first id (the thread root) and the newest ones, like most mail clients.
        val kept = if (ids.size > 10) listOf(ids.first()) + ids.takeLast(9) else ids
        return kept.joinToString(" ").ifEmpty { null }
    }

    /** Addresses in a comma separated field that are not plausible email addresses (a `Name <a@b.c>` form is accepted). */
    fun invalidAddresses(field: String): List<String> =
        split(field).filterNot { TextUtil.looksLikeEmail(if ('<' in it) it.substringAfter('<').substringBefore('>') else it) }
}

/** What a `mailto:` link asks the compose screen to fill in. */
data class MailtoDraft(val to: String = "", val cc: String = "", val subject: String = "", val body: String = "")

object Mailto {
    /** Percent-decodes, but leaves '+' alone (in a mailto: link it is a plus sign, not a space). */
    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** [raw] is the part after `mailto:`, still percent-encoded (Uri.encodedSchemeSpecificPart). */
    fun parse(raw: String): MailtoDraft {
        val to = decode(raw.substringBefore('?'))
        val params = HashMap<String, String>()
        for (p in raw.substringAfter('?', "").split('&')) {
            val kv = p.split('=', limit = 2)
            if (kv.size == 2 && kv[0].isNotEmpty()) params[decode(kv[0]).lowercase()] = decode(kv[1])
        }
        val allTo = listOf(to, params["to"].orEmpty()).filter { it.isNotBlank() }.joinToString(",")
        return MailtoDraft(to = allTo, cc = params["cc"].orEmpty(), subject = params["subject"].orEmpty(), body = params["body"].orEmpty())
    }
}
