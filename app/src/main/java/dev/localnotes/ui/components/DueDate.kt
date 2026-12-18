package dev.localnotes.ui.components

import android.text.BidiFormatter
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun dueLabel(millis: Long): String {
    // The date picker returns a UTC day. A local offset could move it to yesterday.
    val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
        .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    return "Due " + BidiFormatter.getInstance(false).unicodeWrap(date)
}
