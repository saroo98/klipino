package app.klipino.core

/** Finds the pieces of a text that are usually wanted on their own: links, email addresses, phone numbers and codes. */
object TextParts {
    enum class Kind { LINK, EMAIL, PHONE, CODE }
    data class Part(val kind: Kind, val value: String)

    /** Only the start of a very long text is searched. */
    const val MAX_SCAN = 20_000
    /** Codes are looked for in message-sized texts only: in a long text most numbers are not codes. */
    const val CODE_TEXT_LIMIT = 1_000
    const val MAX_PARTS = 12

    // Letters and digits are spelled out as plain sets. On Android the shorthand classes also take the letters
    // and digits of every script, so a code or link written straight after a word in a language without
    // spaces would not be found.
    private const val W = "A-Za-z0-9_"
    private const val D = "0-9"
    private val link = Regex("(?i)(?<![$W])(?:https?://|www\\.)[^\\s<>\"'`，。！？；：、（）【】「」《》]+")
    // The name before the @ is at most 64 characters, which also keeps a long unbroken text quick to search.
    private val email = Regex("(?<![A-Za-z0-9])[A-Za-z0-9][A-Za-z0-9._%+-]{0,63}@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}")
    private val phone = Regex("(?<![$W+.,/#=-])\\+?\\(?[$D][$D ().-]{5,22}[$D](?![$W/]|[.,:-][$D])")
    private val digitCode = Regex("(?<![$W.,/+=\$€£¥₹])(?<![$D][ :-])(?:[$D]{3}[ -][$D]{3}|[$D]{4,8})(?![$W%]|[.,:/-][$D]| [$D])")
    private val mixedCode = Regex("(?<![$W-])(?=[A-Z0-9]*[A-Z])(?=[A-Z0-9]*[$D][A-Z0-9]*[$D])[A-Z0-9]{5,12}(?![$W-])")
    private val date = Regex("[$D]{4}[.-][$D]{1,2}[.-][$D]{1,2}|[$D]{1,2}[.-][$D]{1,2}[.-][$D]{4}")
    private val address = Regex("[$D]{1,3}(?:\\.[$D]{1,3}){3}")
    private val decimal = Regex("[$D]+\\.[$D]+")
    private val years = Regex("(?:19|20)[$D][$D] ?- ?(?:19|20)[$D][$D]")

    /**
     * The parts a saved text's page offers to copy on their own. A [sensitive] text is not searched: its parts would show
     * pieces of it on buttons. No parts means no "Copy a part" line either.
     */
    fun shortcuts(text: String, kinds: Set<Kind>, sensitive: Boolean): List<Part> = if (sensitive) emptyList() else find(text, kinds)

    /**
     * The parts of [text] of the wanted [kinds], in the order they appear, each value once.
     * A part that is the whole text is left out: copying it is what the ordinary copy already does.
     */
    fun find(text: String, kinds: Set<Kind>): List<Part> {
        if (kinds.isEmpty()) return emptyList()
        val scan = if (text.length > MAX_SCAN) text.substring(0, MAX_SCAN) else text
        val whole = text.trim()
        // Each claimed stretch of the text, with the part it gives (none when that kind is not wanted).
        // A later kind never takes characters an earlier one has, so a number inside a link is not offered as a code.
        val taken = ArrayList<Triple<Int, Int, Part?>>()
        fun claim(kind: Kind, start: Int, length: Int, value: String) {
            if (taken.size >= 400 || taken.any { (from, to, _) -> start < to && from < start + length }) return
            taken.add(Triple(start, start + length, Part(kind, value).takeIf { kind in kinds && value != whole }))
        }
        for (match in link.findAll(scan)) {
            val value = trimLink(match.value)
            // What is left after "https://" or "www." has to be an address, not the bare start of one.
            val host = if ("://" in value) value.substringAfter("://") else value.drop(4)
            if (host.length >= 3) claim(Kind.LINK, match.range.first, value.length, value)
        }
        for (match in email.findAll(scan)) claim(Kind.EMAIL, match.range.first, match.value.length, match.value)
        if (Kind.PHONE in kinds) for (match in phone.findAll(scan)) phoneNumber(match.value)?.let { claim(Kind.PHONE, match.range.first, match.value.length, it) }
        if (Kind.CODE in kinds && text.length <= CODE_TEXT_LIMIT) {
            for (match in digitCode.findAll(scan)) {
                val digits = match.value.filter(Char::isDigit)
                if (digits.length != 4 || digits.toInt() !in 1900..2099) claim(Kind.CODE, match.range.first, match.value.length, digits)
            }
            for (match in mixedCode.findAll(scan)) claim(Kind.CODE, match.range.first, match.value.length, match.value)
        }
        return taken.sortedBy { it.first }.mapNotNull { it.third }.distinctBy { it.value }.take(MAX_PARTS)
    }

    /** Sentence punctuation and an unmatched closing bracket after a link are not part of it. */
    private fun trimLink(raw: String): String {
        // How many of each bracket the part that is still kept holds.
        val count = HashMap<Char, Int>()
        for (c in raw) if (c in "()[]{}") count[c] = (count[c] ?: 0) + 1
        var end = raw.length
        while (end > 0) {
            val c = raw[end - 1]
            val open = when (c) { ')' -> '('; ']' -> '['; '}' -> '{'; else -> null }
            val drop = if (open != null) (count[c] ?: 0) > (count[open] ?: 0) else c in ".,;:!?…”’»*_~"
            if (!drop) break
            if (open != null) count[c] = (count[c] ?: 0) - 1
            end--
        }
        return raw.substring(0, end)
    }

    /**
     * A written phone number has 7 to 15 digits; one written as bare digits has 9 to 12, so that shorter
     * codes and longer reference numbers are not taken for one. Dates, decimals, network addresses and
     * year ranges are not phone numbers.
     */
    private fun phoneNumber(raw: String): String? {
        var value = raw
        // "1) 555 123 4567" is a list number and then the phone number.
        if (')' in value && '(' !in value) value = value.substringAfterLast(')').trim()
        if ('(' in value && ')' !in value) value = value.replaceFirst("(", "")
        val digits = value.count(Char::isDigit)
        return when {
            digits !in 7..15 || (digits !in 9..12 && value.all(Char::isDigit)) -> null
            date.matches(value) || address.matches(value) || decimal.matches(value) || years.matches(value) -> null
            else -> value
        }
    }
}
