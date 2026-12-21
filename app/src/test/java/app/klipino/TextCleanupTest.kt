package app.klipino

import app.klipino.core.TextCleanup
import app.klipino.core.TextCleanup.STRIP_TRACKING
import app.klipino.core.TextCleanup.TIDY_WHITESPACE
import org.junit.Assert.*
import org.junit.Test

class TextCleanupTest {
    private fun tidy(s: String) = TextCleanup.tidy(s)
    private fun strip(s: String) = TextCleanup.stripTracking(s)
    private fun assertStripUnchanged(s: String) = assertSame(s, strip(s))

    // tidy

    @Test fun tidyConvertsCrlfAndLoneCrToLf() {
        assertEquals("a\nb\nc\nd", tidy("a\r\nb\rc\nd"))
        assertEquals("a\n\nb", tidy("a\r\r\nb"))
    }
    @Test fun tidyRemovesTrailingSpacesAndTabsAtLineEnds() {
        assertEquals("one\ntwo\nthree", tidy("one  \ntwo\t \r\nthree"))
    }
    @Test fun tidyCollapsesBlankRunsToOneBlankLine() {
        assertEquals("a\n\nb", tidy("a\n\n\n\n\n\nb")) // five blank lines
        assertEquals("a\n\nb", tidy("a\r\n  \r\n\t\r\n\r\n\r\nb")) // whitespace-only lines count as blank
        assertEquals("a\nb\n\nc", tidy("a\nb\n\n\nc"))
    }
    @Test fun tidyTrimsNbspAndZeroWidthAtBothEnds() {
        assertEquals("hello world", tidy("﻿​  \n hello world  ​\n﻿"))
        assertEquals("", tidy(" \r\n\t ​ "))
    }
    @Test fun tidyPreservesIndentationAndInnerSpacing() {
        val code = "fun main() {\n    val x  =  1\n\n\n\n\tif (x > 0) {\n        println(x)   \n\t}\n}\n"
        assertEquals("fun main() {\n    val x  =  1\n\n\tif (x > 0) {\n        println(x)\n\t}\n}", tidy(code))
        assertEquals("a  b\n  c", tidy("a  b  \n  c"))
    }
    @Test fun tidyReturnsSameInstanceWhenAlreadyTidy() {
        for (s in listOf("", "word", "line one\n\n    indented\ttab  inner", "a  b", "x​y")) assertSame(s, tidy(s))
    }

    // stripTracking

    @Test fun removesUtmParametersAndDropsEmptyQuery() {
        assertEquals("https://example.com/page", strip("https://example.com/page?utm_source=news&utm_medium=email&UTM_Campaign=x"))
    }
    @Test fun keepsOtherParametersInOrderWithExactEncoding() {
        assertEquals("https://shop.example/item?id=7&color=red&size=M",
            strip("https://shop.example/item?id=7&utm_source=a&color=red&fbclid=XYZ&size=M"))
        assertEquals("https://example.com/s?q=caf%C3%A9+au+lait&r=%2F&empty=",
            strip("https://example.com/s?q=caf%C3%A9+au+lait&gclid=1&r=%2F&empty="))
        assertEquals("https://example.com/?a&b", strip("https://example.com/?a&utm_source&b"))
        assertEquals("https://example.com/?a=1", strip("https://example.com/?a=1&&utm_term=x&"))
    }
    @Test fun keepsFragment() {
        assertEquals("https://example.com/doc#section-2", strip("https://example.com/doc?utm_campaign=x#section-2"))
        assertEquals("https://example.com/doc?a=1#frag?utm_source=y", strip("https://example.com/doc?a=1&gclid=2#frag?utm_source=y"))
        assertStripUnchanged("https://example.com/#/route?utm_source=x") // '?' inside the fragment is not a query
    }
    @Test fun trailingSentencePunctuationAndBracketsStayOutsideTheUrl() {
        assertEquals("Read https://example.com/a?x=1. Then https://example.com/b! Or https://example.com/c?",
            strip("Read https://example.com/a?utm_source=tw&x=1. Then https://example.com/b?fbclid=1! Or https://example.com/c?gclid=2?"))
        assertEquals("(see https://example.com/wiki/Foo_(bar))", strip("(see https://example.com/wiki/Foo_(bar)?utm_source=x)"))
        assertEquals("[link](https://example.com/) and <https://example.com/>, `https://example.com/`",
            strip("[link](https://example.com/?utm_source=a) and <https://example.com/?fbclid=b>, `https://example.com/?gclid=c`"))
        assertEquals("\"https://example.com/\" 'https://example.com/'", strip("\"https://example.com/?utm_id=1\" 'https://example.com/?utm_id=2'"))
    }
    @Test fun nonAsciiPunctuationEndsTheUrl() {
        assertEquals("看https://youtu.be/abc。谢谢", strip("看https://youtu.be/abc?si=xyz。谢谢"))
        assertEquals("看https://youtu.be/abc谢谢", strip("看https://youtu.be/abc?si=xyz谢谢"))
        assertEquals("“https://example.com/”", strip("“https://example.com/?utm_source=q”"))
        assertEquals("https://de.wikipedia.org/wiki/Straße 🔥", strip("https://de.wikipedia.org/wiki/Straße?utm_source=x 🔥"))
    }
    @Test fun youtubeSiAndFeatureAreRemovedButTimestampKept() {
        assertEquals("https://youtu.be/dQw4w9WgXcQ", strip("https://youtu.be/dQw4w9WgXcQ?si=AbC123_-"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42",
            strip("https://www.youtube.com/watch?v=dQw4w9WgXcQ&feature=share&t=42&si=xyz"))
        assertEquals("https://music.youtube.com/watch?v=abc", strip("https://music.youtube.com/watch?v=abc&si=q"))
        assertEquals("https://WWW.YouTube.COM./watch?v=1", strip("https://WWW.YouTube.COM./watch?v=1&SI=2"))
    }
    @Test fun spotifySiIsRemoved() {
        assertEquals("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC",
            strip("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC?si=8d1f2e3a"))
    }
    @Test fun xAndTwitterShareParamsAreRemoved() {
        assertEquals("https://x.com/user/status/123", strip("https://x.com/user/status/123?s=20&t=AbCd"))
        assertEquals("https://mobile.twitter.com/u/status/1?lang=en",
            strip("https://mobile.twitter.com/u/status/1?ref_src=twsrc%5Etfw&lang=en&ref_url=https%3A%2F%2Fa.b"))
    }
    @Test fun hostSpecificNamesAreKeptOnOtherHosts() {
        assertStripUnchanged("https://example.com/p?si=keep&s=1&t=2&feature=x&share_id=3&rdt=4&cvid=5&ref_src=6")
        assertStripUnchanged("https://notyoutube.com/v?si=1")
        assertStripUnchanged("https://box.com/f?s=abc&t=1")
        assertStripUnchanged("https://youtube.com@evil.example/?si=1") // userinfo, not the host
        assertStripUnchanged("https://www.youtube.com/watch?v=1&t=30&list=PL1&index=2")
        assertEquals("https://www.bing.com/search?q=kotlin", strip("https://www.bing.com/search?q=kotlin&cvid=ABC"))
    }
    @Test fun redditShareParamsAreRemoved() {
        assertEquals("https://www.reddit.com/r/kotlin/comments/abc/title/",
            strip("https://www.reddit.com/r/kotlin/comments/abc/title/?share_id=Xyz&utm_medium=android_app&utm_source=share"))
        assertEquals("https://old.reddit.com/r/a/?sort=new", strip("https://old.reddit.com/r/a/?rdt=123&sort=new"))
    }
    @Test fun handlesManyUrlsUppercaseSchemesPortsAndIpv6() {
        val text = "First HTTPS://Example.COM/x?UTM_Source=a&FBCLID=b&Keep=1, then http://localhost:3000/?gclid=1\n" +
            "untouched https://example.org/a?b=c and http://[2001:db8::1]:8080/path?utm_source=x&k=v end"
        assertEquals("First HTTPS://Example.COM/x?Keep=1, then http://localhost:3000/\n" +
            "untouched https://example.org/a?b=c and http://[2001:db8::1]:8080/path?k=v end", strip(text))
        assertEquals("https://user:pw@x.com:443/a", strip("https://user:pw@x.com:443/a?s=1"))
    }
    @Test fun returnsSameInstanceWhenNothingToStrip() {
        assertStripUnchanged("")
        assertStripUnchanged("plain text with ? and & and http: but no links")
        assertStripUnchanged("ftp://example.com/?utm_source=x")
        assertStripUnchanged("see https://example.com/path. and https://example.com/?q=1&page=2")
        assertStripUnchanged("https:// and http://")
        assertStripUnchanged("https://a.example/redirect?url=https://b.example/?utm_source=x") // inside a param value
    }
    @Test(timeout = 20_000) fun largeAndPathologicalInputsStayLinear() {
        val many = buildString { repeat(50_000) { append("see https://example.com/p$it?utm_source=x&id=$it ") } }
        val cleaned = strip(many)
        assertFalse(cleaned.contains("utm_"))
        assertTrue(cleaned.endsWith("see https://example.com/p49999?id=49999 "))
        val parens = "(".repeat(200_000)
        assertEquals("https://example.com/$parens?" + "a=1&".repeat(100_000).dropLast(1),
            strip("https://example.com/$parens?" + "a=1&".repeat(100_000) + "utm_source=x"))
        val schemes = "https://".repeat(200_000)
        assertSame(schemes, strip(schemes))
        assertEquals("x\n\ny", tidy(" \n".repeat(500_000) + "x" + "\t \r\n".repeat(500_000) + "y"))
    }

    // apply

    @Test fun applyHonoursFlags() {
        val messy = "  https://example.com/?utm_source=x&k=1  \r\n\r\n\r\nnext  "
        assertSame(messy, TextCleanup.apply(messy, 0))
        assertEquals("https://example.com/?utm_source=x&k=1\n\nnext", TextCleanup.apply(messy, TIDY_WHITESPACE))
        assertEquals("  https://example.com/?k=1  \r\n\r\n\r\nnext  ", TextCleanup.apply(messy, STRIP_TRACKING))
        assertEquals("https://example.com/?k=1\n\nnext", TextCleanup.apply(messy, TIDY_WHITESPACE or STRIP_TRACKING))
        val clean = "https://example.com/?k=1\n\nnext"
        assertSame(clean, TextCleanup.apply(clean, TIDY_WHITESPACE or STRIP_TRACKING))
        assertSame(clean, TextCleanup.apply(clean, TIDY_WHITESPACE))
        assertSame(clean, TextCleanup.apply(clean, STRIP_TRACKING))
    }
}
