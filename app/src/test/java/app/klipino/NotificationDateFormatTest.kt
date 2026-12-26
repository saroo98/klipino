package app.klipino

import app.klipino.core.NotificationDateFormat
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class NotificationDateFormatTest {
    private val sample=LocalDateTime.of(2026,12,25,16,7,0).atZone(ZoneId.of("Europe/Berlin"))

    @Test fun formatsTheDefaultAndCustomPatterns() {
        assertEquals("2026-12-25",NotificationDateFormat.format(NotificationDateFormat.DEFAULT_PATTERN,sample,Locale.ROOT))
        assertEquals("25.12.2026",NotificationDateFormat.format("dd.MM.yyyy",sample,Locale.ROOT))
        assertEquals("2026-12-25_16.07.00",NotificationDateFormat.format("yyyy-MM-dd_HH.mm.ss",sample,Locale.ROOT))
        assertEquals("2026-12-25 +01:00 Europe/Berlin",NotificationDateFormat.format("yyyy-MM-dd XXX VV",sample,Locale.ROOT))
    }

    @Test fun validatesDateTimeAndZonePatterns() {
        assertFalse(NotificationDateFormat.isValid(""))
        assertTrue(NotificationDateFormat.isValid("yyyy-MM-dd HH:mm"))
        assertTrue(NotificationDateFormat.isValid("yyyy-MM-dd XXX VV"))
        assertFalse(NotificationDateFormat.isValid("yyyy-JJ-dd"))
        assertFalse(NotificationDateFormat.isValid("x".repeat(NotificationDateFormat.MAX_PATTERN_LENGTH+1)))
    }

    @Test fun rejectsPatternsThatFailForTwoDigitMonthsOrProduceNoText() {
        assertFalse(NotificationDateFormat.isValid("pMM"))
        assertFalse(NotificationDateFormat.isValid("pM"))
        assertFalse(NotificationDateFormat.isValid("[]"))
    }

    @Test fun copyingWithAnInvalidPatternFallsBackToTheDefault() {
        assertEquals("2026-12-25",NotificationDateFormat.format("pMM",sample,Locale.ROOT))
        assertEquals("2026-12-25",NotificationDateFormat.format("pM",sample,Locale.ROOT))
        assertEquals("2026-12-25",NotificationDateFormat.format("[]",sample,Locale.ROOT))
    }
}
