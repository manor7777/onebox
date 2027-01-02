package app.onebox.data

/** Finds the login code in a message, for the notification's Copy button. Better no button than a wrong one. Plain JVM code. */
object Codes {
    private val word = Regex("\\b(code|passcode|otp|pin|password|verification|verify|one[- ]time|2fa|two[- ]factor|log ?in|sign[- ]?in)\\b", RegexOption.IGNORE_CASE)
    /** What makes it a code to type in, rather than mail that merely mentions signing in. */
    private val about = Regex(
        "\\b(passcode|otp|one[- ]time (pass)?(code|word|pin)|(verification|security|log ?in|sign[- ]?in|access|authentication|confirmation|authorization|authorisation|2fa|single[- ]use) (code|pin|number)" +
            "|(your|following|enter|temporary)( [\\w.&'-]+){0,4} (code|pin)|code (is|below)|this code to|code:)(?!\\w)", RegexOption.IGNORE_CASE)
    private val otherCodes = Regex("\\b(promo|promotional|discount|voucher|coupon|offer|gift|referral|zip|postal|post|area|country|error|sort|order|booking|tracking|product|dress|source|qr|bar)[- ]?(code|pin|number)", RegexOption.IGNORE_CASE)
    // 4 to 8 digits, also as 123 456 or 123-456; or 5 to 8 capitals and digits mixed. Not part of something longer.
    private val candidate = Regex("(?<![\\w.,/:#£$€+=&?%-])(?:[A-Z]{1,2}-)?(\\d{3}[ -]\\d{3}|\\d{4,8}|(?=[A-Z]*\\d)(?=\\d*[A-Z])[A-Z0-9]{5,8})(?![\\w/%=]|[.,:-]\\d|[ -]\\d)")

    fun find(subject: String, text: String): String? {
        val t = subject.trim() + "\n" + text.take(3000).replace(Regex("https?://\\S+"), " ")
        if (!about.containsMatchIn(t) || otherCodes.containsMatchIn(t)) return null
        val words = word.findAll(t).map { it.range }.toList()
        return candidate.findAll(t).mapNotNull { m ->
            val v = m.groupValues[1]
            // How far the nearest telling word is; codes are announced before they are given.
            val before = words.filter { it.last < m.range.first }.maxOfOrNull { it.last }?.let { m.range.first - it } ?: Int.MAX_VALUE
            val after = words.filter { it.first > m.range.last }.minOfOrNull { it.first }?.let { it - m.range.last } ?: Int.MAX_VALUE
            val year = v.length == 4 && (v.startsWith("19") || v.startsWith("20"))
            val near = minOf(before, if (after <= 60) after else Int.MAX_VALUE)
            if (near > (if (year) 12 else 120)) null else v.filter { it.isLetterOrDigit() } to near
        }.minByOrNull { it.second }?.first
    }
}
