package app.klipino

import app.klipino.core.TextParts
import app.klipino.core.TextParts.Kind
import org.junit.Assert.*
import org.junit.Test

class TextPartsTest {
    private val all=Kind.values().toSet()
    private fun values(text:String,kinds:Set<Kind> = all)=TextParts.find(text,kinds).map { it.value }
    private fun kinds(text:String)=TextParts.find(text,all).map { it.kind }

    @Test fun linkIsFoundWithoutTheSentenceAroundIt() {
        assertEquals(listOf("https://example.com/a?b=1&c=2"),values("Read this: https://example.com/a?b=1&c=2. Thanks!"))
        assertEquals(listOf("https://example.com/page"),values("(see https://example.com/page)"))
        assertEquals(listOf("https://en.example.org/wiki/Clip_(tool)"),values("It is https://en.example.org/wiki/Clip_(tool), I think"))
        assertEquals(listOf("www.example.com/x"),values("go to www.example.com/x, then stop"))
        assertEquals(listOf("http://localhost:8080/health"),values("curl http://localhost:8080/health;"))
        assertEquals(listOf(Kind.LINK),kinds("HTTPS://EXAMPLE.COM/PATH is loud"))
    }
    @Test fun aTextThatIsOnlyOnePartOffersNothing() {
        assertEquals(emptyList<String>(),values("https://example.com/only"))
        assertEquals(emptyList<String>(),values("  person@example.com \n"))
        assertEquals(emptyList<String>(),values("482913"))
        // A number inside the lone link is still not offered on its own.
        assertEquals(emptyList<String>(),values("https://example.com/order/12345678"))
    }
    @Test fun emailIsFound() {
        assertEquals(listOf("first.last+tag@mail.example.co.uk"),values("Write to first.last+tag@mail.example.co.uk."))
        assertEquals(listOf(Kind.EMAIL),kinds("mailto:someone@example.com now"))
        assertEquals(emptyList<String>(),values("not an address: someone@localhost or @handle"))
    }
    @Test fun phoneNumbersAreFoundAsWritten() {
        assertEquals(listOf("+44 20 7946 0958"),values("Call +44 20 7946 0958 after six"))
        assertEquals(listOf("(555) 123-4567"),values("Office: (555) 123-4567."))
        assertEquals(listOf("555.123.4567"),values("or 555.123.4567 instead"))
        assertEquals(listOf("07700900123"),values("my number is 07700900123, thanks"))
        assertEquals(listOf("+491701234567"),values("Tel:+491701234567"))
        assertEquals(listOf("555 123 4567"),values("1) 555 123 4567 is the first one"))
        assertEquals(listOf(Kind.PHONE),kinds("ring 020-7946-0958 please"))
    }
    @Test fun datesAmountsAndAddressesAreNotPhoneNumbers() {
        val long="x".repeat(TextParts.CODE_TEXT_LIMIT) // long enough that codes are not looked for either
        for(text in listOf("due 2026-12-15 at noon","on 15.12.2026 we meet","server 192.168.100.200 is down","total 1234567.89 paid",
            "from 2019-2024 it grew","card 4111 1111 1111 1111 declined","id 1234567890123456789","ratio 10/2026/12345"))
            assertEquals(text,emptyList<String>(),values("$text $long"))
    }
    @Test fun codesAreFoundInShortTexts() {
        assertEquals(listOf("482913"),values("Your verification code is 482913. Do not share it."))
        assertEquals(listOf("482913"),values("G-482913 is your code"))
        assertEquals(listOf("482913"),values("code:482913"))
        assertEquals(listOf("123456"),values("Use 123-456 to sign in"))
        assertEquals(listOf("123456"),values("Use 123 456 to sign in"))
        assertEquals(listOf("7KXQ2"),values("Your guard code is 7KXQ2"))
        assertEquals(listOf("SAVE20"),values("Use SAVE20 at checkout"))
        assertEquals(listOf(Kind.CODE),kinds("PIN 0412 for the door"))
    }
    @Test fun ordinaryNumbersAreNotCodes() {
        for(text in listOf("See you in 2026 then","It costs $1500 now","about 3.14159 of it","it was 12:3456 or so","up 2500% this year",
            "version 1.2345 is out","ref 12345678901234 only","at 10:30 on 2026-12-15","WELCOME to LONDON","the A4 and the MP3"))
            assertEquals(text,emptyList<String>(),values(text))
    }
    @Test fun codesAreNotLookedForInLongTexts() {
        val long="word ".repeat(TextParts.CODE_TEXT_LIMIT/5)+"482913"
        assertEquals(emptyList<String>(),values(long))
        assertEquals(listOf("https://example.com/x"),values("$long https://example.com/x end"))
    }
    @Test fun onlyTheChosenKindsAreOffered() {
        val text="Mail a@example.com or call +1 555 123 4567, see https://example.com/t/99887766 code 482913"
        assertEquals(listOf("a@example.com","+1 555 123 4567","https://example.com/t/99887766","482913"),values(text))
        assertEquals(listOf("https://example.com/t/99887766"),values(text,setOf(Kind.LINK)))
        assertEquals(listOf("a@example.com","482913"),values(text,setOf(Kind.EMAIL,Kind.CODE)))
        // With links switched off the number inside the link is still not offered as a code.
        assertEquals(listOf("482913"),values(text,setOf(Kind.CODE)))
        assertEquals(emptyList<String>(),values(text,emptySet()))
    }
    @Test fun eachValueOnceInOrderAndCapped() {
        assertEquals(listOf("https://a.example/1","https://b.example/2"),values("https://a.example/1 https://b.example/2 https://a.example/1"))
        val many=(1..40).joinToString(" ") { "https://example.com/$it" }
        assertEquals(TextParts.MAX_PARTS,values(many).size)
        assertEquals("https://example.com/1",values(many).first())
    }
    @Test fun partsRightAfterAWordInALanguageWithoutSpacesAreFound() {
        assertEquals(listOf("482913"),values("验证码482913，请勿泄露"))
        assertEquals(listOf("482913"),values("認証コードは482913です"))
        assertEquals(listOf("https://example.com/a"),values("详见https://example.com/a。"))
        assertEquals(listOf("someone@example.com"),values("メールsomeone@example.comまで"))
        assertEquals(listOf("+81 3 1234 5678"),values("電話+81 3 1234 5678まで"))
    }
    @Test fun everyKindInOneTextComesInReadingOrder() {
        assertEquals(listOf("482913","a@example.org","+44 20 7946 0958","www.example.com/x"),
            values("Code 482913. Mail a@example.org or call +44 20 7946 0958, see www.example.com/x."))
        assertEquals(emptyList<String>(),values("\u0664\u0668\u0662\u0669\u0661\u0663 and Total 1,234.50"))
    }
    @Test fun theBareStartOfALinkIsNotALink() {
        assertEquals(emptyList<String>(),values("check www... later"))
        assertEquals(emptyList<String>(),values("then http:// and nothing"))
        assertEquals(listOf("www.a.io"),values("see www.a.io now"))
    }
    @Test fun longUnbrokenTextsAreSearchedQuickly() {
        val started=System.nanoTime()
        assertEquals(emptyList<String>(),values("a".repeat(TextParts.MAX_SCAN)+" end"))
        assertEquals(emptyList<String>(),values("0123456789abcdef-_".repeat(1_100)+" end"))
        assertEquals(listOf("https://example.com/x"),values("see https://example.com/x"+")".repeat(TextParts.MAX_SCAN-30)+" end"))
        assertEquals(listOf("someone@example.com"),values("x".repeat(70)+" someone@example.com "+"y".repeat(5_000)))
        assertTrue("took ${(System.nanoTime()-started)/1_000_000} ms",System.nanoTime()-started<2_000_000_000L)
    }
    @Test fun aVeryLongTextIsSearchedOnlyAtItsStart() {
        val text="https://start.example/a "+"x".repeat(TextParts.MAX_SCAN)+" https://end.example/b"
        assertEquals(listOf("https://start.example/a"),values(text))
    }
    @Test fun aSensitiveTextOffersNoPartsAndAPlainOneOffersItsOwn() {
        // A made-up booking confirmation: on an ordinary saved text its code, link, phone number and email each get a chip.
        val booking="Booking KX4829Q confirmed. Manage at https://example.com/b/KX4829Q or call +44 20 7946 0958, help@example.com"
        assertEquals(listOf(Kind.CODE,Kind.LINK,Kind.PHONE,Kind.EMAIL),TextParts.shortcuts(booking,all,sensitive=false).map { it.kind })
        // The same text marked sensitive shows none: a chip would put a piece of it on screen, and the page shows no "Copy a part" line.
        assertEquals(emptyList<TextParts.Part>(),TextParts.shortcuts(booking,all,sensitive=true))
        // A text with nothing to copy on its own, or with every kind turned off, gets no line and no empty strip.
        assertEquals(emptyList<TextParts.Part>(),TextParts.shortcuts("Buy milk and bread on the way home",all,sensitive=false))
        assertEquals(emptyList<TextParts.Part>(),TextParts.shortcuts(booking,emptySet(),sensitive=false))
    }
}
