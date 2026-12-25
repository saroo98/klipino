package app.klipino.core

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.UnsupportedTemporalTypeException
import java.util.Locale

object NotificationDateFormat {
    const val DEFAULT_PATTERN="yyyy-MM-dd"
    const val MAX_PATTERN_LENGTH=64

    fun format(pattern:String,dateTime:ZonedDateTime=ZonedDateTime.now(),locale:Locale=Locale.getDefault()):String =
        DateTimeFormatter.ofPattern(pattern,locale).format(dateTime)

    fun isValid(pattern:String):Boolean {
        if(pattern.isBlank() || pattern.length>MAX_PATTERN_LENGTH)return false
        return try {
            val sample=LocalDateTime.of(2000,1,2,3,4,5).atZone(ZoneId.of("UTC"))
            format(pattern,sample,Locale.ROOT)
            true
        } catch (_:IllegalArgumentException) {
            false
        } catch (_:UnsupportedTemporalTypeException) {
            false
        }
    }
}
