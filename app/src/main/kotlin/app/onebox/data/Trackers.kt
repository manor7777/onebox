package app.onebox.data

/**
 * Finds the invisible images that tell a sender when and where their mail was opened: images of a pixel or two, and those of
 * known tracking services. A best guess, as nothing marks them as such. Plain JVM code.
 */
object Trackers {
    /** The mail without its trackers, and how many there were. */
    class Result(val html: String, val count: Int)

    private val img = Regex("<img\\b(?:[^>\"']++|\"[^\"]*\"|'[^']*')*>", RegexOption.IGNORE_CASE)
    private fun attribute(name: String) = Regex("\\s$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>\"']+))", RegexOption.IGNORE_CASE)
    private val src = attribute("src"); private val width = attribute("width"); private val height = attribute("height"); private val style = attribute("style")
    private val styleWidth = Regex("(?:^|[;\\s])width\\s*:\\s*([\\d.]+)(?:px)?\\s*(?:!important)?\\s*(?:;|$)", RegexOption.IGNORE_CASE)
    private val styleHeight = Regex("(?:^|[;\\s])height\\s*:\\s*([\\d.]+)(?:px)?\\s*(?:!important)?\\s*(?:;|$)", RegexOption.IGNORE_CASE)
    private val services = Regex(
        "list-manage\\.com/track/open|/wf/open\\?|mailtrack\\.io/|/e[23]t/(to|o)/|mailfoogae\\.appspot\\.com|sidekickopen|google-analytics\\.com/|googleadservices\\.com/|facebook\\.com/tr[/?]|" +
            "awstrack\\.me/|pixel\\.(mailbutler|watch|app)|open\\.convertkit|trk\\.klclick|/track/open|/open\\.aspx|/trackopen|/email[_-]?open|superhuman\\.com/", RegexOption.IGNORE_CASE)
    /** Tiny images that only make room in old layouts. */
    private val spacer = Regex("/(spacer|blank|clear|transparent|shim|space)[\\w-]*\\.(gif|png)$", RegexOption.IGNORE_CASE)

    private fun Regex.of(tag: String) = find(tag)?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } }

    private fun isTracker(tag: String): Boolean {
        val url = TextUtil.decodeEntities(src.of(tag).orEmpty()).trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        if (services.containsMatchIn(url)) return true
        val css = style.of(tag).orEmpty()
        fun size(attr: Regex, inStyle: Regex) = (inStyle.find(css)?.groupValues?.get(1) ?: attr.of(tag)?.removeSuffix("px"))?.trim()?.toDoubleOrNull()
        val w = size(width, styleWidth) ?: return false
        val h = size(height, styleHeight) ?: return false
        return w <= 2 && h <= 2 && !spacer.containsMatchIn(url)
    }

    fun strip(html: String): Result {
        var n = 0
        val out = img.replace(html) { if (isTracker(it.value)) { n++; "" } else it.value }
        return Result(out, n)
    }
}
