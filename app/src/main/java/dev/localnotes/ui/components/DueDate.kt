package dev.localnotes.ui.components

import android.text.BidiFormatter
import android.text.format.DateFormat
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private fun local(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

fun dueLabel(millis: Long): String {
    val text = local(millis).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
    return "Due " + BidiFormatter.getInstance(false).unicodeWrap(text)
}

/** Asks for a day, then a time. The reminder rings at that moment. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuePicker(current: Long?, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    var pickTime by rememberSaveable { mutableStateOf(false) }
    val start = local(current ?: System.currentTimeMillis())
    // The date picker works in UTC days.
    val day = rememberDatePickerState(start.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    val at = if (current != null) start.toLocalTime() else LocalTime.of(9, 0)
    val time = rememberTimePickerState(at.hour, at.minute, DateFormat.is24HourFormat(LocalContext.current))
    if (!pickTime) {
        DatePickerDialog(onDismissRequest = onDismiss,
            confirmButton = { TextButton({ pickTime = true }, enabled = day.selectedDateMillis != null) { Text("Next") } },
            dismissButton = { TextButton(onDismiss) { Text("Cancel") } }) { DatePicker(day) }
    } else GlassDialog(onDismiss,
        confirmButton = {
            TextButton({
                day.selectedDateMillis?.let {
                    val date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    onPick(date.atTime(time.hour, time.minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
                }
                onDismiss()
            }) { Text("Set") }
        },
        title = { Text("Remind me at") }, text = { TimePicker(time) },
        dismissButton = { TextButton({ pickTime = false }) { Text("Back") } })
}
