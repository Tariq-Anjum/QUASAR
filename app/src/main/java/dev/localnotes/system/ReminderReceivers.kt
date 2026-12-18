package dev.localnotes.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.localnotes.app
import kotlinx.coroutines.launch

/** Handles internal alarm and notification button actions. Kept non-exported. */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val noteId = intent.getStringExtra(NoteReminders.EXTRA_NOTE_ID)
        val pending = goAsync()
        context.app.scope.launch {
            try {
                when (action) {
                    NoteReminders.ACTION_ALARM -> NoteReminders.rescheduleAll(context)
                    NoteReminders.ACTION_DONE -> if (!noteId.isNullOrBlank()) {
                        NoteReminders.markDone(context, noteId)
                        NoteReminders.rescheduleAll(context)
                    }
                    NoteReminders.ACTION_SNOOZE -> if (!noteId.isNullOrBlank()) {
                        NoteReminders.snoozeOneHour(context, noteId)
                        NoteReminders.rescheduleAll(context)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Re-plans note reminders after reboot, app update, or clock/timezone changes. */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in SUPPORTED_ACTIONS) return
        val pending = goAsync()
        context.app.scope.launch {
            try {
                NoteReminders.rescheduleAll(context)
                if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) NoteReminders.tellUpdated(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
