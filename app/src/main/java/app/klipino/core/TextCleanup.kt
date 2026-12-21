package app.klipino.core

/**
 * Optional cleanups for captured clipboard text. Pure JVM, no regex, single linear pass per cleanup;
 * every function returns the input instance when there is nothing to change.
 */
object TextCleanup {
    const val TIDY_WHITESPACE = 1
    const val STRIP_TRACKING = 2

    /** Applies the enabled cleanups; returns the input instance unchanged when nothing changes. */
    fun apply(text: String, flags: Int): String {
        var result = text
        if ((flags and STRIP_TRACKING) != 0) result = stripTracking(result)
        if ((flags and TIDY_WHITESPACE) != 0) result = tidy(result)
        return result
    }

    /**
     * Trims leading/trailing whitespace (incl. NBSP U+00A0, zero-width U+200B/U+FEFF), removes trailing
     * spaces/tabs at line ends, converts CRLF/CR to LF, collapses 3+ consecutive newlines to exactly 2
     * (one blank line). Never changes spacing inside a line, so indentation of every line after the
     * first non-blank one survives.
     */
    fun tidy(text: String): String {
        var start = 0
        var end = text.length
        while (start < end && isTrim(text[start])) start++
        while (end > start && isTrim(text[end - 1])) end--
        if (start == end) return if (text.isEmpty()) text else ""
        val out = StringBuilder(end - start)
        var newlines = 0
        var blankFrom = -1 // start of a pending run of spaces/tabs; dropped if a line break follows
        var i = start
        while (i < end) {
            when (val c = text[i]) {
                '\r', '\n' -> {
                    if (c == '\r' && i + 1 < end && text[i + 1] == '\n') i++
                    newlines++
                    blankFrom = -1
                }
                ' ', '\t' -> if (blankFrom < 0) blankFrom = i
                else -> {
                    if (newlines > 0) { out.append('\n'); if (newlines > 1) out.append('\n'); newlines = 0 }
                    if (blankFrom >= 0) { out.append(text, blankFrom, i); blankFrom = -1 }
                    out.append(c)
                }
            }
            i++
        }
        return if (out.length == text.length && text.contentEquals(out)) text else out.toString()
    }

    /** Removes known tracking query parameters from every http(s) URL inside the text, keeping everything else byte-identical. */
    fun stripTracking(text: String): String {
        val firstSeparator = text.indexOf("://")
        if (firstSeparator < 0) return text
        var out: StringBuilder? = null
        var copied = 0
        var i = maxOf(0, firstSeparator - 5) // no "http(s)://" can start earlier
        while (i < text.length) {
            val c = text[i]
            val schemeLength = when {
                c != 'h' && c != 'H' -> 0
                text.regionMatches(i, "https://", 0, 8, ignoreCase = true) -> 8
                text.regionMatches(i, "http://", 0, 7, ignoreCase = true) -> 7
                else -> 0
            }
            if (schemeLength == 0) { i++; continue }
            val authorityStart = i + schemeLength
            val end = urlEnd(text, authorityStart)
            var query = -1
            var queryEnd = end
            for (k in authorityStart until end) {
                val ch = text[k]
                if (ch == '#') { queryEnd = k; break }
                if (ch == '?' && query < 0) query = k
            }
            if (query >= 0) {
                val host = hostKind(text, authorityStart, query)
                if (hasTracking(text, query + 1, queryEnd, host)) {
                    val sb = out ?: StringBuilder(text.length).also { out = it }
                    sb.append(text, copied, query) // '?' is re-added only if a parameter survives
                    appendKept(sb, text, query + 1, queryEnd, host)
                    copied = queryEnd
                }
            }
            i = end // resume after the URL: nested "https://" inside a parameter value stays untouched
        }
        val sb = out ?: return text
        return sb.append(text, copied, text.length).toString()
    }

    private fun isTrim(c: Char) = c.isWhitespace() || c == '\u200B' || c == '\uFEFF'

    /**
     * URL ends before whitespace/control chars, one of <>"'`, an unbalanced ) or ], or non-ASCII
     * punctuation/symbols; inside the query/fragment any non-ASCII char ends it (copied URLs are
     * percent-encoded there, while CJK text often follows a URL without a space). Trailing .,;:!? stay text.
     */
    private fun urlEnd(text: String, from: Int): Int {
        var parens = 0
        var brackets = 0
        var inQuery = false
        var i = from
        while (i < text.length) {
            val c = text[i]
            when {
                c == '(' -> parens++
                c == ')' -> if (parens == 0) break else parens--
                c == '[' -> brackets++
                c == ']' -> if (brackets == 0) break else brackets--
                c == '?' || c == '#' -> inQuery = true
                c <= ' ' || c == '\u007F' || c == '<' || c == '>' || c == '"' || c == '\'' || c == '`' -> break
                c >= '\u0080' && (inQuery || !Character.isLetterOrDigit(c)) -> break
            }
            i++
        }
        while (i > from && text[i - 1] in ".,;:!?") i--
        return i
    }

    private const val YOUTUBE = 1
    private const val SPOTIFY = 2
    private const val TWITTER = 4
    private const val REDDIT = 8
    private const val BING = 16

    /** Classifies the host of the authority starting at [from]; [limit] is the query's '?'. */
    private fun hostKind(text: String, from: Int, limit: Int): Int {
        var authorityEnd = from
        while (authorityEnd < limit && text[authorityEnd] != '/') authorityEnd++
        var start = from
        for (k in from until authorityEnd) if (text[k] == '@') start = k + 1
        if (start < authorityEnd && text[start] == '[') return 0 // IPv6 literal
        var end = start
        while (end < authorityEnd && text[end] != ':') end++
        if (end > start && text[end - 1] == '.') end--
        var kind = 0
        if (hostIs(text, start, end, "youtube.com") || hostIs(text, start, end, "youtu.be")) kind = kind or YOUTUBE
        if (hostIs(text, start, end, "spotify.com")) kind = kind or SPOTIFY
        if (hostIs(text, start, end, "x.com") || hostIs(text, start, end, "twitter.com")) kind = kind or TWITTER
        if (hostIs(text, start, end, "reddit.com")) kind = kind or REDDIT
        if (hostIs(text, start, end, "bing.com")) kind = kind or BING
        return kind
    }

    /** Host equals [domain] or is a subdomain of it (label boundary, so notyoutube.com does not match). */
    private fun hostIs(text: String, start: Int, end: Int, domain: String): Boolean {
        val length = end - start
        val d = domain.length
        if (length < d || !text.regionMatches(end - d, domain, 0, d, ignoreCase = true)) return false
        return length == d || text[end - d - 1] == '.'
    }

    private val GLOBAL_PARAMS = hashSetOf(
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "mc_cid", "mc_eid", "igshid", "igsh",
        "yclid", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsctatracking", "mkt_tok", "oly_anon_id",
        "oly_enc_id", "rb_clickid", "s_cid", "vero_conv", "vero_id", "wickedid", "ttclid", "twclid", "li_fat_id",
        "epik", "srsltid", "_branch_match_id", "_branch_referrer", "sc_cid",
    )
    private const val MAX_NAME_LENGTH = 16 // longest known name; longer names skip the lowercase allocation

    private fun isTracking(text: String, start: Int, end: Int, host: Int): Boolean {
        val length = end - start
        if (length == 0) return false
        if (length >= 4 && text.regionMatches(start, "utm_", 0, 4, ignoreCase = true)) return true
        if (length > MAX_NAME_LENGTH) return false
        val name = text.substring(start, end).lowercase()
        return name in GLOBAL_PARAMS || when (name) {
            "si" -> (host and (YOUTUBE or SPOTIFY)) != 0
            "feature" -> (host and YOUTUBE) != 0
            "s", "t", "ref_src", "ref_url" -> (host and TWITTER) != 0
            "share_id", "rdt" -> (host and REDDIT) != 0
            "cvid" -> (host and BING) != 0
            else -> false
        }
    }

    /** Calls [action] with (segmentStart, nameEnd, segmentEnd) for each '&'-separated query segment. */
    private inline fun forEachParam(text: String, from: Int, to: Int, action: (Int, Int, Int) -> Unit) {
        var start = from
        while (start < to) {
            var end = start
            var nameEnd = -1
            while (end < to && text[end] != '&') { if (nameEnd < 0 && text[end] == '=') nameEnd = end; end++ }
            action(start, if (nameEnd < 0) end else nameEnd, end)
            start = end + 1
        }
    }

    private fun hasTracking(text: String, from: Int, to: Int, host: Int): Boolean {
        forEachParam(text, from, to) { start, nameEnd, _ -> if (isTracking(text, start, nameEnd, host)) return true }
        return false
    }

    /** Appends surviving parameters verbatim, in order, prefixed by '?' (empty segments are dropped). */
    private fun appendKept(out: StringBuilder, text: String, from: Int, to: Int, host: Int) {
        var separator = '?'
        forEachParam(text, from, to) { start, nameEnd, end ->
            if (end > start && !isTracking(text, start, nameEnd, host)) {
                out.append(separator).append(text, start, end)
                separator = '&'
            }
        }
    }
}
