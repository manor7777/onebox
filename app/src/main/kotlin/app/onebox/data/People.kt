package app.onebox.data

/** Someone to write to. */
data class Person(val name: String, val address: String)

/** Address suggestions, from mail already on the phone (no contacts permission). Plain JVM code. */
object People {
    private val robots = Regex("(^|[._+-])(no-?_?reply|do-?not-?reply|donotreply|mailer-daemon|bounces?|notifications?)([._+-]|@|$)", RegexOption.IGNORE_CASE)

    /** The address being typed: what follows the last comma. */
    fun typing(field: String) = field.substringAfterLast(',').trim()

    /** [field] with the address being typed replaced by [address], ready for the next one. */
    fun complete(field: String, address: String): String {
        val before = field.substringBeforeLast(',', "").trim()
        return (if (before.isEmpty()) "" else "$before, ") + address + ", "
    }

    /**
     * Up to [max] people whose name or address has a part starting with what is being typed. Those you wrote to before
     * ([recent], newest first) come first, then whoever writes most. Automatic senders and those already in the field are left out.
     */
    fun suggest(field: String, recent: List<String>, mail: List<MailItem>, mine: Set<String>, max: Int = 4): List<Person> {
        val q = typing(field).lowercase()
        if (q.length < 2) return emptyList()
        val skip = (field.split(',').dropLast(1).map { it.trim().lowercase() } + mine.map { it.lowercase() } + q).toSet()
        val names = HashMap<String, String>()
        val count = HashMap<String, Int>()
        for (m in mail) {
            val from = m.fromAddr.lowercase()
            if (from.isNotEmpty()) {
                count.merge(from, 2, Int::plus)
                if (m.fromName.isNotBlank() && !m.fromName.contains('@')) names.putIfAbsent(from, m.fromName)
            }
            (m.toAddrs.split(',') + m.ccAddrs.split(',')).forEach { a -> a.trim().lowercase().takeIf { it.isNotEmpty() }?.let { count.merge(it, 1, Int::plus) } }
        }
        val rank = recent.map { it.lowercase() }.distinct().withIndex().associate { it.value to it.index }
        fun hit(s: String) = s.startsWith(q) || s.split(' ', '.', '_', '-', '@', '+').any { it.startsWith(q) }
        return (rank.keys + count.keys).asSequence()
            .filter { it !in skip && (it in rank || !robots.containsMatchIn(it)) && (hit(it) || hit(names[it].orEmpty().lowercase())) }
            .sortedWith(compareBy<String> { rank[it] ?: Int.MAX_VALUE }.thenByDescending { count[it] ?: 0 }.thenBy { it })
            .take(max).map { Person(names[it].orEmpty(), it) }.toList()
    }
}

/** Searching the lists already on the phone; the server searches the rest (see Imap.search). */
object MailSearch {
    fun words(query: String) = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(6)

    fun matches(m: MailItem, words: List<String>) = words.isNotEmpty() && words.all { w ->
        listOf(m.fromName, m.fromAddr, m.to, m.toAddrs, m.subject, m.snippet.orEmpty()).any { it.contains(w, ignoreCase = true) }
    }

    /** Both lists as one, newest first, each message once. */
    fun merge(a: List<MailItem>, b: List<MailItem>) = (a + b).distinctBy { it.key }.sortedByDescending { it.date }

    /** One of each message: the same mail can be in several folders (on Gmail, the inbox and All mail). The inbox's copy is kept. */
    fun unique(list: List<MailItem>): List<MailItem> {
        fun id(m: MailItem) = m.messageId?.takeIf { it.isNotBlank() }?.let { m.accountId to it }
        val inInbox = list.filter { it.folder.equals("INBOX", true) }.mapNotNull(::id).toSet()
        val seen = HashSet<Pair<String, String>>()
        return list.filter { m -> val k = id(m); k == null || ((m.folder.equals("INBOX", true) || k !in inInbox) && seen.add(k)) }
    }
}
