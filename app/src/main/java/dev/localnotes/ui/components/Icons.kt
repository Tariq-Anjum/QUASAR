package dev.localnotes.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.ui.graphics.vector.ImageVector
import dev.localnotes.core.model.NoteType

val NoteType.icon: ImageVector
    get() = when (this) {
        NoteType.TEXT -> Icons.AutoMirrored.Outlined.Notes
        NoteType.MARKDOWN -> Icons.Outlined.Code
        NoteType.CHECKLIST -> Icons.Outlined.Checklist
        NoteType.TODO -> Icons.Outlined.TaskAlt
        NoteType.DIARY -> Icons.Outlined.Book
        NoteType.BUDGET -> Icons.Outlined.AccountBalanceWallet
        NoteType.ITINERARY -> Icons.Outlined.Flight
        NoteType.VOICE -> Icons.Outlined.Mic
    }

/** One line telling a person what each kind of note is for. */
val NoteType.blurb: String
    get() = when (this) {
        NoteType.TEXT -> "Plain writing, nothing fancy"
        NoteType.MARKDOWN -> "Headings, bold, lists and tables"
        NoteType.CHECKLIST -> "Tick things off as you go"
        NoteType.TODO -> "Tasks with a due date"
        NoteType.DIARY -> "Today's entry, with your mood"
        NoteType.BUDGET -> "Money in, money out, what's left"
        NoteType.ITINERARY -> "Trip plan, day by day"
        NoteType.VOICE -> "Speak, and get it written down"
    }
