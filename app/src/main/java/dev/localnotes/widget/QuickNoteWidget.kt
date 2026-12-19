package dev.localnotes.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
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
        internal fun views(context: Context, urgentCount: Int, options: Bundle): RemoteViews {
            return RemoteViews(context.packageName, R.layout.widget_quick_note).apply {
                val solid = context.app.settings.state.value.solid
                val background = if (solid) R.drawable.widget_solid else R.drawable.widget_background
                setInt(android.R.id.background, "setBackgroundResource", background)
                setOnClickPendingIntent(R.id.widget_write, capture(context, QuickCaptureActivity.MODE_TEXT, 1))
                setOnClickPendingIntent(R.id.widget_voice, open(context, MainActivity.ACTION_NEW_VOICE, 2))
                setOnClickPendingIntent(R.id.widget_list, open(context, MainActivity.ACTION_NEW_LIST, 3))
                setOnClickPendingIntent(R.id.widget_urgent, open(context, MainActivity.ACTION_SHOW_URGENT, 4))
                val count = if (urgentCount == 0) context.getString(R.string.widget_no_urgent)
                    else context.resources.getQuantityString(R.plurals.widget_urgent_count, urgentCount, urgentCount)
                setTextViewText(R.id.widget_urgent, count)
                setContentDescription(R.id.widget_urgent, context.getString(R.string.widget_open_urgent, count))
                styleControls(options, solid)
            }
        }

        private fun RemoteViews.styleControls(options: Bundle, solid: Boolean) {
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            // The smallest dimensions keep labels legible in both launcher orientations.
            val textSp = when {
                width >= 250 && height >= 210 -> 19f
                width >= 250 && height >= 156 -> 16f
                width >= 140 && height >= 210 -> 15f
                width >= 180 && height >= 164 -> 14f
                else -> 13f
            }
            val ink = if (solid) R.color.widget_solid_ink else android.R.color.white
            for (label in intArrayOf(R.id.widget_write_label, R.id.widget_voice_label, R.id.widget_list_label, R.id.widget_urgent)) {
                setTextViewTextSize(label, TypedValue.COMPLEX_UNIT_SP, textSp)
                setColorStateList(label, "setTextColor", ink)
            }
            for (icon in intArrayOf(R.id.widget_write_icon, R.id.widget_voice_icon, R.id.widget_list_icon)) {
                setViewLayoutWidth(icon, textSp + 3, TypedValue.COMPLEX_UNIT_DIP)
                setViewLayoutHeight(icon, textSp + 3, TypedValue.COMPLEX_UNIT_DIP)
                setColorStateList(icon, "setImageTintList", ink)
            }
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
                    ids.forEach { id -> manager.updateAppWidget(id, views(context, urgent, manager.getAppWidgetOptions(id))) }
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
