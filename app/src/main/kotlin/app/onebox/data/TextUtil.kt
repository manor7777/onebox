package app.onebox.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Pure text helpers (no Android), unit-tested on the JVM. */
object TextUtil {
    private val dropBlocks = Regex("(?is)<(style|script|head|title|xml)\\b[^>]*>.*?</\\1\\s*>")
    private val unclosedStyle = Regex("(?is)<style\\b[^>]*>.*?(?=<body\\b|$)")
    private val comments = Regex("(?s)<!--.*?-->|<!\\[(?:end)?if[^\\]]*\\]>")
    private val cssRule = Regex("[^{}\\n]{1,200}\\{[^{}]*:[^{}]*\\}")
    private val markupTag = Regex("(?i)</?(html|head|body|div|table|td|tr|span|p|style|meta|font|br)\\b[^>]*>")
    private val breaks = Regex("(?i)<(br|/p|/div|/tr|/li|/h[1-6])[^>]*>")
    private val tags = Regex("(?s)<[^>]+>")
    private val numeric = Regex("&#(x?[0-9a-fA-F]+);")
    private val spaces = Regex("[ \\t\\u00A0\\u200B\\u200C\\u034F]+")
    private val blankLines = Regex("\\n\\s*\\n+")

    fun htmlToText(html: String): String {
        var s = html.replace(comments, "").replace(dropBlocks, " ").replace(unclosedStyle, " ").replace(breaks, "\n").replace(tags, " ")
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&zwnj;", "").replace("&rsquo;", "’")
            .replace("&lsquo;", "‘").replace("&ldquo;", "“").replace("&rdquo;", "”")
            .replace("&mdash;", "—").replace("&ndash;", "–").replace("&hellip;", "…")
        s = numeric.replace(s) { m ->
            val v = m.groupValues[1]
            val code = if (v.startsWith("x") || v.startsWith("X")) v.drop(1).toIntOrNull(16) else v.toIntOrNull()
            code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
        }
        s = s.replace("&amp;", "&")
        return s.lines().joinToString("\n") { it.replace(spaces, " ").trim() }.replace(blankLines, "\n\n").trim()
    }

    /**
     * True if a "plain text" part is really markup: CSS rules or HTML tags. Some senders' generated text parts are the
     * HTML with only the tags removed, leaving the styles ("html, body { font-family: ... }") as the visible text.
     */
    fun looksLikeMarkup(text: String): Boolean {
        val head = text.take(4000)
        return cssRule.findAll(head).take(2).count() >= 2 || markupTag.findAll(head).take(3).count() >= 3
    }

    /** One line for the list: no quoted replies, no "On ... wrote:" line, whitespace collapsed, at most [max] chars. */
    fun snippet(text: String, max: Int = 180): String {
        val lines = text.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(">") }
        val cut = lines.indexOfFirst { (it.startsWith("On ") && it.endsWith("wrote:")) || it == "-- " || it.startsWith("-----Original Message") }
        val kept = if (cut >= 0) lines.take(cut) else lines
        val joined = kept.joinToString(" ").replace(spaces, " ").trim()
        return if (joined.length <= max) joined else joined.take(max).trimEnd() + "…"
    }

    /** Gmail-style list date: the time today, "9 Dec" this year, otherwise a short date. */
    fun listDate(epochMs: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        if (epochMs <= 0) return ""
        val d = Instant.ofEpochMilli(epochMs).atZone(zone)
        val n = Instant.ofEpochMilli(now).atZone(zone)
        return when {
            d.toLocalDate() == n.toLocalDate() -> d.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
            d.year == n.year -> d.format(DateTimeFormatter.ofPattern("d MMM", locale))
            else -> d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale))
        }
    }

    /** The list's section headings: Today, Yesterday, a weekday within the last week, then a date. */
    fun dayLabel(epochMs: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        if (epochMs <= 0) return "Older"
        val d = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        val n = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = java.time.temporal.ChronoUnit.DAYS.between(d, n)
        return when {
            days <= 0L -> "Today"
            days == 1L -> "Yesterday"
            days < 7L -> d.format(DateTimeFormatter.ofPattern("EEEE", locale))
            d.year == n.year -> d.format(DateTimeFormatter.ofPattern("d MMMM", locale))
            else -> d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", locale))
        }
    }

    fun fullDate(epochMs: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        if (epochMs <= 0) "" else Instant.ofEpochMilli(epochMs).atZone(zone)
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))

    fun initial(name: String): String = name.trim().trimStart('"', '\'', '<').firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"

    fun replySubject(subject: String) = if (subject.trim().lowercase().startsWith("re:")) subject.trim() else "Re: ${subject.trim()}"
    fun forwardSubject(subject: String) = if (subject.trim().lowercase().let { it.startsWith("fwd:") || it.startsWith("fw:") }) subject.trim() else "Fwd: ${subject.trim()}"

    fun quote(text: String) = text.lines().joinToString("\n") { "> $it" }

    fun escapeHtml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val links = Regex("(https?://[^\\s<>\"']+)")

    /** Plain-text mail as HTML: escaped, links made clickable, line breaks kept. */
    fun plainToHtml(text: String) = "<div style=\"white-space:pre-wrap;word-wrap:break-word\">" +
        links.replace(escapeHtml(text)) { "<a href=\"${it.value}\">${it.value}</a>" } + "</div>"

    /** Plain text (a quoted reply, a mailto body) as the starting HTML of the editor: escaped, one line per `<div>`. */
    fun plainToEditorHtml(text: String) = text.replace("\r\n", "\n").lines().joinToString("") { l -> "<div>" + (if (l.isEmpty()) "<br>" else escapeHtml(l)) + "</div>" }

    private val colorSchemeMeta = Regex("(?i)<meta[^>]+name\\s*=\\s*[\"']?(color-scheme|supported-color-schemes)[\"']?[^>]*>")
    private val colorSchemeCss = Regex("(?i)(supported-)?color-schemes?\\s*:\\s*[^;\"'}]*;?")

    /**
     * Removes a mail's "I support dark mode" declarations. WebView won't darken a page that declares them, but most
     * mail that does still shows light backgrounds, so in dark mode Onebox darkens every mail itself.
     */
    fun stripColorScheme(html: String) = html.replace(colorSchemeMeta, "").replace(colorSchemeCss, "")

    fun looksLikeEmail(s: String) = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(s.trim())
}
