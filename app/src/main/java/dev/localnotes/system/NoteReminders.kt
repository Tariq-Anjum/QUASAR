package dev.localnotes.system

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import dev.localnotes.MainActivity
import dev.localnotes.R
import dev.localnotes.app
import dev.localnotes.core.model.Note
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Schedules inexact due-date alarms and posts lock-screen-safe reminder notifications. */
object NoteReminders {
    const val CHANNEL_ID = "note_reminders"
    const val ACTION_ALARM = "dev.localnotes.REMINDER_ALARM"
    const val ACTION_DONE = "dev.localnotes.REMINDER_DONE"
    const val ACTION_SNOOZE = "dev.localnotes.REMINDER_SNOOZE"
    const val ACTION_OPEN_NOTE = "dev.localnotes.OPEN_NOTE"
    const val EXTRA_NOTE_ID = "note_id"

    private const val PREFS_NAME = "reminder_state"
    private const val KEY_FIRED_PREFIX = "fired:"
    private const val KEY_NOTIFIED_IDS = "notified_ids"
    private const val KEY_PERM_ASKED = "permission_asked"
    private const val KEY_RATIONALE_SHOWN = "rationale_shown"
    private const val NOTIFICATION_ID = 1001
    private const val REQUEST_ALARM = 3001
    private const val REQUEST_PERM = 3002
    private const val SNOOZE_MS = 60L * 60 * 1000
    private const val OVERDUE_CATCHUP_MS = 48L * 60 * 60 * 1000

    private val mutex = Mutex()
    @Volatile private var promptedThisSession = false

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.reminder_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.reminder_channel_desc)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    /** Android doesn't let an app reopen itself after an update, so offer it instead. */
    fun tellUpdated(context: Context) {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        val note = Notification.Builder(context, CHANNEL_ID).setSmallIcon(R.drawable.ic_tile_quick_note)
            .setContentTitle("QUASAR ${AppUpdate.version(context)} is installed").setContentText("Tap to open.").setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE)).build()
        context.getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID + 1, note)
    }

    suspend fun rescheduleAll(context: Context) {
        val notes = context.app.repo.notesWithDueDate()
        syncAndSchedule(context.applicationContext, notes)
    }

    suspend fun syncAndSchedule(context: Context, notes: List<Note>) = mutex.withLock {
        val appContext = context.applicationContext
        ensureChannel(appContext)
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val manager = appContext.getSystemService(NotificationManager::class.java)
        val now = System.currentTimeMillis()
        val activeIds = notes.map { it.id }.toSet()

        val previousNotified = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()).orEmpty().toMutableSet()
        val toRemove = previousNotified.filter { it !in activeIds }
        toRemove.forEach { id ->
            manager?.cancel(id, NOTIFICATION_ID)
            previousNotified.remove(id)
        }

        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith(KEY_FIRED_PREFIX)) {
                val id = key.removePrefix(KEY_FIRED_PREFIX)
                if (id !in activeIds) editor.remove(key)
            }
        }

        var nextDueAt: Long? = null
        for (note in notes) {
            val dueAt = note.dueAt ?: continue
            val firedKey = KEY_FIRED_PREFIX + note.id
            val firedAt = prefs.getLong(firedKey, -1L)

            if (dueAt <= now) {
                if (firedAt != dueAt) {
                    if (now - dueAt > OVERDUE_CATCHUP_MS) {
                        editor.putLong(firedKey, dueAt)
                    } else if (postNotification(appContext, manager, note)) {
                        previousNotified.add(note.id)
                        editor.putLong(firedKey, dueAt)
                    }
                }
            } else {
                if (firedAt != -1L && firedAt != dueAt) {
                    editor.remove(firedKey)
                }
                if (nextDueAt == null || dueAt < nextDueAt) {
                    nextDueAt = dueAt
                }
            }
        }

        editor.putStringSet(KEY_NOTIFIED_IDS, previousNotified).apply()
        scheduleAlarm(appContext, nextDueAt)
    }

    suspend fun markDone(context: Context, noteId: String) = mutex.withLock {
        val appContext = context.applicationContext
        appContext.getSystemService(NotificationManager::class.java)?.cancel(noteId, NOTIFICATION_ID)
        clearTracking(appContext, noteId)
        val repo = appContext.app.repo
        val note = repo.get(noteId)
        if (note != null && !note.deleted && note.dueAt != null) {
            repo.save(note.copy(dueAt = null))
        }
    }

    suspend fun snoozeOneHour(context: Context, noteId: String) = mutex.withLock {
        val appContext = context.applicationContext
        appContext.getSystemService(NotificationManager::class.java)?.cancel(noteId, NOTIFICATION_ID)
        clearTracking(appContext, noteId)
        val repo = appContext.app.repo
        val note = repo.get(noteId)
        if (note != null && !note.deleted) {
            repo.save(note.copy(dueAt = System.currentTimeMillis() + SNOOZE_MS))
        }
    }

    fun maybeRequestPermission(activity: Activity) {
        if (promptedThisSession) return
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val prefs = activity.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            if (prefs.getBoolean(KEY_RATIONALE_SHOWN, false)) return
            promptedThisSession = true
            prefs.edit().putBoolean(KEY_RATIONALE_SHOWN, true).apply()
            AlertDialog.Builder(activity)
                .setTitle(R.string.reminder_perm_title)
                .setMessage(R.string.reminder_perm_message)
                .setPositiveButton(R.string.reminder_perm_allow) { _, _ ->
                    prefs.edit().putBoolean(KEY_PERM_ASKED, true).apply()
                    activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_PERM)
                }
                .setNegativeButton(R.string.reminder_perm_later, null)
                .show()
        } else if (!prefs.getBoolean(KEY_PERM_ASKED, false)) {
            promptedThisSession = true
            prefs.edit().putBoolean(KEY_PERM_ASKED, true).apply()
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_PERM)
        }
    }

    private fun clearTracking(context: Context, noteId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()).orEmpty().toMutableSet()
        set.remove(noteId)
        prefs.edit()
            .remove(KEY_FIRED_PREFIX + noteId)
            .putStringSet(KEY_NOTIFIED_IDS, set)
            .apply()
    }

    private fun scheduleAlarm(context: Context, triggerAtMillis: Long?) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = alarmPendingIntent(context)
        if (triggerAtMillis == null) {
            alarmManager.cancel(pending)
        } else {
            // Inexact alarm: avoids SCHEDULE_EXACT_ALARM while still waking Doze reasonably near dueAt.
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pending)
        }
    }

    private fun alarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ReminderActionReceiver::class.java).setAction(ACTION_ALARM)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_ALARM,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun postNotification(context: Context, manager: NotificationManager?, note: Note): Boolean {
        if (manager == null) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val tapIntent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_NOTE)
            .setData(Uri.parse("quasar://note/${note.id}"))
            .putExtra(EXTRA_NOTE_ID, note.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tapPending = PendingIntent.getActivity(
            context,
            note.id.hashCode(),
            tapIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val donePending = actionPendingIntent(context, ACTION_DONE, note.id, 1)
        val snoozePending = actionPendingIntent(context, ACTION_SNOOZE, note.id, 2)

        val publicVersion = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_reminder)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.reminder_public_text))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()

        val title = note.title.ifBlank { context.getString(R.string.reminder_untitled) }
        val preview = note.body.lineSequence().firstOrNull { it.isNotBlank() }?.take(120)
            ?: context.getString(R.string.reminder_due_now)

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_reminder)
            .setContentTitle(title)
            .setContentText(preview)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(tapPending)
            .setAutoCancel(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    context.getString(R.string.reminder_action_done),
                    donePending,
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    null,
                    context.getString(R.string.reminder_action_snooze),
                    snoozePending,
                ).build()
            )
            .build()

        return try {
            manager.notify(note.id, NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun actionPendingIntent(context: Context, action: String, noteId: String, salt: Int): PendingIntent {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(action)
            .setData(Uri.parse("quasar://reminder/$noteId/$action"))
            .putExtra(EXTRA_NOTE_ID, noteId)
        return PendingIntent.getBroadcast(
            context,
            noteId.hashCode() * 31 + salt,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
