package app.klipino.core

import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object NotificationDateFormat {
    const val DEFAULT_PATTERN="yyyy-MM-dd"
    const val MAX_PATTERN_LENGTH=64

    fun format(pattern:String,dateTime:ZonedDateTime=ZonedDateTime.now(),locale:Locale=Locale.getDefault()):String {
        val formatted=try { formatStrict(pattern,dateTime,locale) }
            catch (_:DateTimeException) { return formatStrict(DEFAULT_PATTERN,dateTime,locale) }
            catch (_:IllegalArgumentException) { return formatStrict(DEFAULT_PATTERN,dateTime,locale) }
        return formatted.ifBlank { formatStrict(DEFAULT_PATTERN,dateTime,locale) }
    }

    fun isValid(pattern:String):Boolean {
        if(pattern.isBlank() || pattern.length>MAX_PATTERN_LENGTH)return false
        return try {
            val sample=LocalDateTime.of(2000,12,31,23,59,59).atZone(ZoneId.of("UTC"))
            formatStrict(pattern,sample,Locale.ROOT).isNotBlank()
        } catch (_:IllegalArgumentException) {
            false
        } catch (_:DateTimeException) {
            false
        }
    }

    private fun formatStrict(pattern:String,dateTime:ZonedDateTime,locale:Locale):String =
        DateTimeFormatter.ofPattern(pattern,locale).format(dateTime)
}
