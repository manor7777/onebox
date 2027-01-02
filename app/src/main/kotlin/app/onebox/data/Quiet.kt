package app.onebox.data

/**
 * Which mail arrives without a notification: everything from some senders, and from others only what has certain words in its
 * subject (their maintenance notices, but not their sign-in alerts). Plain JVM code.
 */
object Quiet {
    private fun tidy(s: String) = s.trim().replace(Regex("\\s+"), " ")
    private fun address(s: String) = s.trim().lowercase()

    /** A subject rule as it is stored: the sender's address, a line break, the words. Null if there is nothing to match by. */
    fun rule(addr: String, words: String): String? {
        val w = tidy(words)
        return if (address(addr).isEmpty() || w.length < MIN) null else address(addr) + "\n" + w
    }
    const val MIN = 3
    fun senderOf(rule: String) = rule.substringBefore('\n')
    fun wordsOf(rule: String) = rule.substringAfter('\n')

    /** [words] stand in [subject] just so, whatever the capitals and spacing. */
    fun hits(subject: String, words: String) = tidy(words).let { it.length >= MIN && tidy(subject).contains(it, ignoreCase = true) }

    fun isQuiet(addr: String, subject: String, senders: Set<String>, rules: Set<String>) =
        address(addr).let { a -> a in senders || rules.any { senderOf(it) == a && hits(subject, wordsOf(it)) } }

    /** What to offer as the words for mail like this: the longest part of the subject without numbers, as those differ each time. */
    fun suggest(subject: String): String {
        val s = tidy(subject).replace(Regex("^((re|fwd?|aw|wg)\\s*:\\s*)+", RegexOption.IGNORE_CASE), "")
        val part = s.split(Regex("\\S*\\d\\S*")).map { it.trim { c -> !c.isLetterOrDigit() } }.maxByOrNull { it.length }.orEmpty()
        return if (part.length >= MIN) part else s
    }
}
