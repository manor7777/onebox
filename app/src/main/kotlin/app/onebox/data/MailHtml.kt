package app.onebox.data

/** Makes mail written for a desktop fit a phone without being zoomed out to unreadable. Plain JVM code. */
object MailHtml {
    /** The look of a mail that brings none, and the rules that keep one within the phone's width. */
    const val CSS = "body{margin:0;padding:14px;font-family:sans-serif;font-size:15px;line-height:1.45;color:#202124;background:#fff;word-wrap:break-word;overflow-wrap:break-word}" +
        // break-word, not anywhere: "anywhere" lets a table column shrink to one letter (words stacked letter by letter).
        // Long links get their own places to break: see fit. What is still wider than the phone is zoomed out to fit.
        "td,th{word-break:normal!important;overflow-wrap:normal!important}" +
        // Layouts of a fixed width (600 pixels, usually) narrow to the phone as far as what is in them allows.
        "@media(max-width:600px){table,div,center{max-width:100%!important}table,div{min-width:0!important}}" +
        "img{max-width:100%!important;height:auto!important}img[data-small]{max-width:none!important}pre{white-space:pre-wrap}a{color:#1a73e8}"

    private const val LONG = 24
    private val rawText = listOf("style", "script", "title", "textarea", "xmp")

    /** An image's own width in pixels. */
    private val imgWidth = Regex("[\\s;\"']width\\s*[=:]\\s*[\"']?\\s*(\\d{1,5})(?![\\d.%])", RegexOption.IGNORE_CASE)

    /**
     * [html] ready to be shown with [CSS]: every long run without a space (a link, mostly) gets places to break, so it can't
     * stretch the whole mail (copied text stays the same), and small images are marked.
     */
    fun fit(html: String): String {
        val out = StringBuilder(html.length + 256)
        var i = 0
        while (i < html.length) {
            if (html[i] == '<') {
                val end = skipMarkup(html, i)
                // Icons keep their size: in a narrowed table they would be the first to be squeezed.
                if (html.startsWith("<img", i, ignoreCase = true) && imgWidth.find(html.substring(i, end))?.let { it.groupValues[1].toInt() <= 96 } == true) {
                    out.append("<img data-small").append(html, i + 4, end)
                } else out.append(html, i, end)
                i = end
                continue
            }
            var end = i
            while (end < html.length && html[end] in '!'..'~' && html[end] != '<') end++
            if (end == i) { out.append(html[i++]); continue }
            if (end - i <= LONG) out.append(html, i, end) else breakWord(html, i, end, out)
            i = end
        }
        return out.toString()
    }

    private fun breakWord(s: String, from: Int, to: Int, out: StringBuilder) {
        var i = from; var run = 0
        while (i < to) {
            // An entity such as &amp; is one character.
            val semi = if (s[i] == '&') s.indexOf(';', i).takeIf { it in i + 2..minOf(i + 10, to - 1) && (i + 1 until it).all { k -> s[k].isLetterOrDigit() || s[k] == '#' } } else null
            val next = (semi ?: i) + 1
            out.append(s, i, next); run++
            if (next < to && (run >= LONG || (run >= 8 && s[i] in "/?&=_.,-"))) { out.append("<wbr>"); run = 0 }
            i = next
        }
    }

    /** Where the tag, comment or style sheet that starts at [i] ends. */
    private fun skipMarkup(s: String, i: Int): Int {
        fun after(what: String, from: Int) = s.indexOf(what, from, ignoreCase = true).let { if (it < 0) s.length else it + what.length }
        if (s.startsWith("<!--", i)) return after("-->", i + 4)
        val c = s.getOrNull(i + 1) ?: return i + 1
        if (!c.isLetter() && c != '/' && c != '!' && c != '?') return i + 1 // a lone "<"
        var k = i + 1; var quote = ' '
        while (k < s.length) {
            val ch = s[k]
            if (quote != ' ') { if (ch == quote) quote = ' ' } else if ((ch == '"' || ch == '\'') && s[k - 1] == '=') quote = ch else if (ch == '>') break
            k++
        }
        if (k >= s.length) return s.length
        val name = s.substring(i + 1, minOf(i + 12, s.length)).takeWhile { it.isLetterOrDigit() }.lowercase()
        return if (name in rawText) after("</$name", k + 1).let { e -> s.indexOf('>', e).let { if (it < 0) s.length else it + 1 } } else k + 1
    }
}
