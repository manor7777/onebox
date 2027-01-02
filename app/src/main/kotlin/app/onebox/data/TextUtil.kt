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
    private val entity = Regex("&(#[xX]?[0-9a-fA-F]{1,7}|[a-zA-Z][a-zA-Z0-9]{1,15});")
    // Invisible characters senders pad previews with (soft hyphens, zero-width joiners, combining grapheme joiners...).
    private val invisible = Regex("[\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180E\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\u3164\\uFEFF\\uFFA0]")
    private val spaces = Regex("[ \\t\\u00A0\\u1680\\u2000-\\u200A\\u202F\\u205F\\u3000]+")
    private val named = mapOf(
        "nbsp" to " ", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "amp" to "&",
        "shy" to "", "zwnj" to "", "zwj" to "", "lrm" to "", "rlm" to "",
        "ensp" to " ", "emsp" to " ", "thinsp" to " ", "hairsp" to " ",
        "rsquo" to "’", "lsquo" to "‘", "ldquo" to "“", "rdquo" to "”", "sbquo" to "‚", "bdquo" to "„",
        "laquo" to "«", "raquo" to "»", "lsaquo" to "‹", "rsaquo" to "›",
        "mdash" to "—", "ndash" to "–", "hellip" to "…", "bull" to "•", "middot" to "·", "prime" to "′",
        "copy" to "©", "reg" to "®", "trade" to "™", "deg" to "°", "plusmn" to "±", "times" to "×", "divide" to "÷",
        "euro" to "€", "pound" to "£", "yen" to "¥", "cent" to "¢", "sect" to "§", "para" to "¶",
        "frac12" to "½", "frac14" to "¼", "frac34" to "¾", "iexcl" to "¡", "iquest" to "¿",
        "rarr" to "→", "larr" to "←", "uarr" to "↑", "darr" to "↓", "check" to "✓", "hearts" to "♥", "star" to "☆",
        "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "euml" to "ë", "aacute" to "á", "agrave" to "à", "acirc" to "â",
        "auml" to "ä", "aring" to "å", "atilde" to "ã", "iacute" to "í", "iuml" to "ï", "oacute" to "ó", "ocirc" to "ô",
        "ouml" to "ö", "otilde" to "õ", "oslash" to "ø", "uacute" to "ú", "ugrave" to "ù", "uuml" to "ü", "ccedil" to "ç",
        "ntilde" to "ñ", "szlig" to "ß", "aelig" to "æ", "Eacute" to "É", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü",
    )

    /** Decodes HTML entities in one pass (so "&amp;lt;" stays "&lt;"); unknown names are left as they are. */
    fun decodeEntities(s: String): String = if ('&' !in s) s else entity.replace(s) { m ->
        val v = m.groupValues[1]
        if (v.startsWith("#")) {
            val code = if (v[1] == 'x' || v[1] == 'X') v.drop(2).toIntOrNull(16) else v.drop(1).toIntOrNull()
            code?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
        } else named[v] ?: m.value
    }
    private val blankLines = Regex("\\n\\s*\\n+")

    fun htmlToText(html: String): String {
        var s = html.replace(comments, "").replace(dropBlocks, " ").replace(unclosedStyle, " ").replace(breaks, "\n").replace(tags, " ")
        s = decodeEntities(s)
        return s.replace(invisible, "").lines().joinToString("\n") { it.replace(spaces, " ").trim() }.replace(blankLines, "\n\n").trim()
    }

    /**
     * True if a "plain text" part is really markup: CSS rules or HTML tags. Some senders' generated text parts are the
     * HTML with only the tags removed, leaving the styles ("html, body { font-family: ... }") as the visible text.
     */
    fun looksLikeMarkup(text: String): Boolean {
        val head = text.take(4000)
        return cssRule.findAll(head).take(2).count() >= 2 || markupTag.findAll(head).take(3).count() >= 3
    }

    private val noHtml = Regex(
        "(e-?mail|mail|messages?)\\s+(client|program|reader|app|application|software|viewer)\\b[^.!?]{0,80}?(not|n['’]t|unable|cannot)\\b[^.!?]{0,40}?\\b(support|display|show|render|view|read|accept|handle)\\w*\\b[^.!?]{0,40}?\\b(html|rich text|formatt(ed|ing)|this (format|message|e-?mail))" +
            "|\\b(can(no|['’])t|unable to|not able to|trouble|problems?|difficulty)\\s+(see|seeing|view|viewing|read|reading|display|displaying)\\b[^.!?]{0,40}\\bhtml\\b" +
            "|\\b(requires?|need|enable|use|using)\\b[^.!?]{0,40}\\bhtml\\b[^.!?]{0,30}\\b(client|reader|viewer|capable|enabled|compatible|mail|e-?mail|message)", RegexOption.IGNORE_CASE)
    private val elsewhere = Regex("\\b(view|open|read|see)\\b[^.!?]{0,40}\\b(browser|online|web ?page|html version)\\b", RegexOption.IGNORE_CASE)
    private val url = Regex("https?://\\S+")

    /**
     * True if a "plain text" part only stands in for the real, HTML one: "your email client doesn't support HTML", or a few
     * words and a link to read the mail in the browser.
     */
    fun isStandIn(text: String): Boolean {
        val head = text.take(1500).replace(Regex("\\s+"), " ")
        return noHtml.containsMatchIn(head) || (elsewhere.containsMatchIn(head) && text.replace(url, "").trim().length < 250)
    }

    /** One line for the list: no quoted replies, no "On ... wrote:" line, whitespace collapsed, at most [max] chars. */
    fun snippet(text: String, max: Int = 180): String {
        // Plain-text parts sometimes carry HTML entities too ("&shy;" filler after the preheader).
        val lines = decodeEntities(text).replace(invisible, "").lines().map { it.replace(spaces, " ").trim() }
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
