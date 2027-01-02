package app.onebox.data

/**
 * How to leave a mailing list, from the message's List-Unsubscribe headers (RFC 2369, RFC 8058). In order of preference:
 * [oneClick], a web address that only needs a POST; [mail], an email to send; [page], a web page to open. Plain JVM code.
 */
data class Unsubscribe(val oneClick: String? = null, val mail: MailtoDraft? = null, val page: String? = null) {
    companion object {
        private val entry = Regex("<([^<>]+)>")

        /** [header] is List-Unsubscribe and [post] is List-Unsubscribe-Post. Null if there is nothing usable. */
        fun parse(header: String?, post: String?): Unsubscribe? {
            if (header.isNullOrBlank()) return null
            val links = entry.findAll(header).map { it.groupValues[1].filterNot { c -> c.isWhitespace() || c.isISOControl() } }.toList()
            val https = links.firstOrNull { it.startsWith("https://", true) }
            val mail = links.firstOrNull { it.startsWith("mailto:", true) }?.let { link ->
                val d = Mailto.parse(link.substring("mailto:".length))
                // One plain address, and nothing in the subject that could add headers.
                val to = d.to.split(',').first().trim()
                if (!TextUtil.looksLikeEmail(to)) null
                else MailtoDraft(to, subject = d.subject.filterNot { it.isISOControl() }.trim().ifEmpty { "unsubscribe" }, body = d.body.ifBlank { "unsubscribe" })
            }
            val oneClick = https.takeIf { post.orEmpty().replace(" ", "").trim().equals("List-Unsubscribe=One-Click", true) }
            val page = https ?: links.firstOrNull { it.startsWith("http://", true) }
            return if (mail == null && page == null) null else Unsubscribe(oneClick, mail, page)
        }

        /** Blocking: asks the sender's server to unsubscribe. True if it accepted. */
        fun post(url: String): Boolean {
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.instanceFollowRedirects = false // a one-click address answers itself; a redirect means a page to visit
            c.connectTimeout = 15_000; c.readTimeout = 20_000
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.setRequestProperty("User-Agent", "Onebox")
            return try {
                c.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray()) }
                c.responseCode in 200..299
            } finally { c.disconnect() }
        }
    }
}
