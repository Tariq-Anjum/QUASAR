package dev.localnotes.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import dev.localnotes.MainActivity
import dev.localnotes.R
import dev.localnotes.app
import dev.localnotes.data.NoteFilter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Home-screen widget: one tap to jot an urgent note, or start a voice note or list. */
class QuickNoteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending: PendingResult? = goAsync()
        updateWidgets(context, manager, ids) { pending?.finish() }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val pending: PendingResult? = goAsync()
        updateWidgets(context, manager, intArrayOf(appWidgetId)) { pending?.finish() }
    }

    companion object {
        fun views(context: Context, urgentCount: Int) = RemoteViews(context.packageName, R.layout.widget_quick_note).apply {
            val background = if (context.app.settings.state.value.solid) R.drawable.widget_solid else R.drawable.widget_background
            setInt(android.R.id.background, "setBackgroundResource", background)
            setOnClickPendingIntent(R.id.widget_write, capture(context, QuickCaptureActivity.MODE_TEXT, 1))
            setOnClickPendingIntent(R.id.widget_voice, open(context, MainActivity.ACTION_NEW_VOICE, 2))
            setOnClickPendingIntent(R.id.widget_list, open(context, MainActivity.ACTION_NEW_LIST, 3))
            setOnClickPendingIntent(R.id.widget_count_target, open(context, MainActivity.ACTION_SHOW_URGENT, 4))
            setTextViewText(
                R.id.widget_urgent,
                if (urgentCount == 0) context.getString(R.string.widget_no_urgent)
                else context.resources.getQuantityString(R.plurals.widget_urgent_count, urgentCount, urgentCount),
            )
        }

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
            onDone: () -> Unit = {},
        ) {
            context.app.scope.launch {
                try {
                    val urgent = context.app.repo.observe(NoteFilter.WithTag("urgent"), "").first().size
                    ids.forEach { manager.updateAppWidget(it, views(context, urgent)) }
                } finally {
                    onDone()
                }
            }
        }

        private fun capture(context: Context, mode: String, code: Int): PendingIntent =
            PendingIntent.getActivity(
                context,
                code,
                Intent(context, QuickCaptureActivity::class.java)
                    .putExtra(QuickCaptureActivity.EXTRA_MODE, mode)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private fun open(context: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getActivity(
                context,
                code,
                Intent(context, MainActivity::class.java)
                    .setAction(action)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Call after notes change so the urgent count stays right. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickNoteWidget::class.java))
            if (ids.isNotEmpty()) updateWidgets(context, manager, ids)
        }
    }
}
