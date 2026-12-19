package dev.localnotes.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.net.toUri
import dev.localnotes.MainActivity
import dev.localnotes.R
import dev.localnotes.app
import dev.localnotes.core.content.Budget
import dev.localnotes.core.content.Checklist
import dev.localnotes.core.content.Diary
import dev.localnotes.core.content.Itinerary
import dev.localnotes.core.content.Markdown
import dev.localnotes.core.model.Folder
import dev.localnotes.core.model.Note
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.NoteFilter
import dev.localnotes.data.ThemeMode
import dev.localnotes.system.NoteReminders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Home-screen widget: lens-glass background, quick actions, and size-adaptive notes/to-dos/reminders. */
class QuickNoteWidget : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TICK_TODO) {
            val noteId = intent.getStringExtra(EXTRA_NOTE_ID)
            val idx = intent.getIntExtra(EXTRA_TODO_INDEX, -1)
            val expectedText = intent.getStringExtra(EXTRA_TODO_TEXT)
            if (noteId != null && idx >= 0) {
                val pending = goAsync()
                context.app.scope.launch {
                    try {
                        toggleTodoItem(context, noteId, idx, expectedText)
                        refreshAll(context)
                    } finally {
                        pending.finish()
                    }
                }
                return
            }
        }
        super.onReceive(context, intent)
    }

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

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetPrefs.delete(context, appWidgetIds)
    }

    private enum class SizeBucket { SMALL, WIDE, TALL, LARGE }

    private data class OpenTodo(
        val noteId: String,
        val noteTitle: String,
        val itemIndex: Int,
        val text: String,
    )

    companion object {
        const val ACTION_TICK_TODO = "dev.localnotes.widget.TICK_TODO"
        private const val EXTRA_NOTE_ID = "note_id"
        private const val EXTRA_TODO_INDEX = "todo_index"
        private const val EXTRA_TODO_TEXT = "todo_text"

        private fun bucketFor(widthDp: Int, heightDp: Int): SizeBucket = when {
            widthDp >= 250 && heightDp >= 250 -> SizeBucket.LARGE
            widthDp >= 250 -> SizeBucket.WIDE
            heightDp >= 250 -> SizeBucket.TALL
            else -> SizeBucket.SMALL
        }

        internal fun isDarkTheme(context: Context): Boolean {
            return when (context.app.settings.state.value.theme) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            }
        }

        internal fun isSolidLook(context: Context): Boolean {
            val powerSave = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
            return context.app.settings.state.value.solid || powerSave
        }

        internal fun views(context: Context, urgentCount: Int, options: Bundle): RemoteViews =
            buildSingleSizeViews(
                context = context,
                widgetId = AppWidgetManager.INVALID_APPWIDGET_ID,
                widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180).coerceAtLeast(140),
                heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 168).coerceAtLeast(156),
                urgentCount = urgentCount,
                notes = emptyList(),
                folders = emptyList(),
                config = WidgetConfig(AppWidgetManager.INVALID_APPWIDGET_ID),
                wallpaper = null,
                wallpaperStale = false,
                renderBitmap = false,
            )

        private fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
            onDone: () -> Unit = {},
        ) {
            context.app.scope.launch {
                var wallpaper: Bitmap? = null
                try {
                    val repo = context.app.repo
                    val urgentCount = repo.observe(NoteFilter.WithTag("urgent"), "").first().size
                    val allNotes = repo.observe(NoteFilter.All, "").first()
                    val folders = repo.observeFolders().first()
                    val solid = isSolidLook(context)

                    WidgetPrefs.checkWallpaperChanged(context)
                    val stale = WidgetPrefs.isWallpaperStale(context)
                    if (!solid && !stale && WidgetPrefs.hasWallpaper(context)) {
                        wallpaper = withContext(Dispatchers.IO) { WidgetPrefs.loadWallpaperBitmap(context) }
                    }

                    for (id in ids) {
                        val options = manager.getAppWidgetOptions(id)
                        val config = WidgetPrefs.get(context, id)
                        val filteredNotes = if (config.folderId != null) {
                            allNotes.filter { it.folderId == config.folderId }
                        } else {
                            allNotes
                        }
                        val rv = buildWidgetRemoteViews(
                            context = context,
                            widgetId = id,
                            options = options,
                            urgentCount = urgentCount,
                            notes = filteredNotes,
                            folders = folders,
                            config = config,
                            wallpaper = wallpaper,
                            wallpaperStale = stale,
                        )
                        manager.updateAppWidget(id, rv)
                    }
                } finally {
                    wallpaper?.recycle()
                    onDone()
                }
            }
        }

        private suspend fun buildWidgetRemoteViews(
            context: Context,
            widgetId: Int,
            options: Bundle,
            urgentCount: Int,
            notes: List<Note>,
            folders: List<Folder>,
            config: WidgetConfig,
            wallpaper: Bitmap?,
            wallpaperStale: Boolean,
        ): RemoteViews {
            val sizes: List<SizeF> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                @Suppress("DEPRECATION")
                options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                    ?.filter { it.width > 0f && it.height > 0f }
                    ?.take(2)
                    .orEmpty()
            } else emptyList()

            if (sizes.size >= 2) {
                val map = LinkedHashMap<SizeF, RemoteViews>(sizes.size)
                for (sz in sizes) {
                    map[sz] = withContext(Dispatchers.Default) {
                        buildSingleSizeViews(
                            context = context,
                            widgetId = widgetId,
                            widthDp = sz.width.roundToInt(),
                            heightDp = sz.height.roundToInt(),
                            urgentCount = urgentCount,
                            notes = notes,
                            folders = folders,
                            config = config,
                            wallpaper = wallpaper,
                            wallpaperStale = wallpaperStale,
                            renderBitmap = true,
                        )
                    }
                }
                return RemoteViews(map)
            }

            val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180).coerceAtLeast(140)
            val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 168).coerceAtLeast(156)
            val wDp = sizes.firstOrNull()?.width?.roundToInt() ?: minW
            val hDp = sizes.firstOrNull()?.height?.roundToInt() ?: maxH
            return withContext(Dispatchers.Default) {
                buildSingleSizeViews(
                    context = context,
                    widgetId = widgetId,
                    widthDp = wDp,
                    heightDp = hDp,
                    urgentCount = urgentCount,
                    notes = notes,
                    folders = folders,
                    config = config,
                    wallpaper = wallpaper,
                    wallpaperStale = wallpaperStale,
                    renderBitmap = true,
                )
            }
        }

        private fun buildSingleSizeViews(
            context: Context,
            widgetId: Int,
            widthDp: Int,
            heightDp: Int,
            urgentCount: Int,
            notes: List<Note>,
            folders: List<Folder>,
            config: WidgetConfig,
            wallpaper: Bitmap?,
            wallpaperStale: Boolean,
            renderBitmap: Boolean,
        ): RemoteViews {
            val bucket = bucketFor(widthDp, heightDp)
            val layoutId = when (bucket) {
                SizeBucket.SMALL -> R.layout.widget_quick_note
                SizeBucket.WIDE -> R.layout.widget_wide
                SizeBucket.TALL -> R.layout.widget_tall
                SizeBucket.LARGE -> R.layout.widget_large
            }
            val dark = isDarkTheme(context)
            val solid = isSolidLook(context)
            val density = context.resources.displayMetrics.density
            val estWPx = (widthDp * density).roundToInt()
            val estHPx = (heightDp * density).roundToInt()

            val rv = RemoteViews(context.packageName, layoutId)

            // 1. Background: Solid look or Lens-refracted glass bitmap
            if (solid) {
                rv.setViewVisibility(R.id.widget_bg_image, View.GONE)
                rv.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_solid)
            } else if (renderBitmap) {
                val (bmpW, bmpH) = LensGlass.targetBitmapSize(context, widthDp, heightDp)
                val sysRadiusPx = runCatching {
                    context.resources.getDimension(android.R.dimen.system_app_widget_background_radius)
                }.getOrDefault(22f * density)
                val cornerInBmp = sysRadiusPx * (bmpW.toFloat() / estWPx.coerceAtLeast(1))
                val spec = LensGlass.Spec(
                    widthPx = bmpW,
                    heightPx = bmpH,
                    cornerRadiusPx = cornerInBmp,
                    dark = dark,
                    extraBlur = config.blurredHere,
                )
                val patchRect = if (wallpaper != null && config.bounds != null && !wallpaperStale) {
                    val (screenW, screenH) = WidgetPrefs.screenSizePx(context)
                    WidgetPrefs.mapScreenRectToWallpaper(
                        widgetRect = config.bounds,
                        screenW = screenW,
                        screenH = screenH,
                        imgW = wallpaper.width,
                        imgH = wallpaper.height,
                        pageScroll = config.pageScroll,
                        nudgeX = config.nudgeX,
                        nudgeY = config.nudgeY,
                    )
                } else null

                val bgBitmap = LensGlass.render(spec, wallpaper, patchRect)
                rv.setInt(android.R.id.background, "setBackgroundResource", 0)
                rv.setViewVisibility(R.id.widget_bg_image, View.VISIBLE)
                rv.setImageViewBitmap(R.id.widget_bg_image, bgBitmap)
            } else {
                rv.setViewVisibility(R.id.widget_bg_image, View.GONE)
                rv.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_background)
            }

            val inkRes = when {
                solid -> R.color.widget_solid_ink
                dark -> R.color.widget_glass_dark_ink
                else -> R.color.widget_glass_light_ink
            }
            val mutedRes = when {
                solid -> R.color.widget_solid_muted
                dark -> R.color.widget_glass_dark_muted
                else -> R.color.widget_glass_light_muted
            }
            val cardBgRes = if (dark || solid && isNightConfig(context)) R.drawable.widget_card_dark else R.drawable.widget_card_light

            // 2. Common actions (Write, Voice, List, Urgent / Line up)
            val writeAnchor = when (bucket) {
                SizeBucket.SMALL -> WidgetAnchor.TOP_FULL
                SizeBucket.WIDE -> WidgetAnchor.WIDE_LEFT_TOP
                SizeBucket.TALL, SizeBucket.LARGE -> WidgetAnchor.BOTTOM_LEFT
            }
            val voiceAnchor = when (bucket) {
                SizeBucket.SMALL, SizeBucket.WIDE -> WidgetAnchor.BOTTOM_LEFT
                SizeBucket.TALL, SizeBucket.LARGE -> WidgetAnchor.BOTTOM_CENTER
            }
            val listAnchor = WidgetAnchor.BOTTOM_RIGHT

            rv.setOnClickPendingIntent(
                R.id.widget_write,
                captureIntent(context, widgetId, writeAnchor, estWPx, estHPx, 1),
            )
            rv.setOnClickPendingIntent(R.id.widget_voice, voiceIntent(context, widgetId))
            rv.setOnClickPendingIntent(
                R.id.widget_list,
                openMainIntent(context, MainActivity.ACTION_NEW_LIST, widgetId, listAnchor, estWPx, estHPx, 3),
            )

            // Line up / wallpaper update prompt vs Urgent count
            val needsLineUp = !solid && config.bounds == null
            val needsWallpaperUpdate = !solid && wallpaperStale
            val urgentText = when {
                needsWallpaperUpdate -> context.getString(R.string.widget_wallpaper_changed)
                needsLineUp -> context.getString(R.string.widget_tap_to_line_up)
                urgentCount == 0 -> context.getString(R.string.widget_no_urgent)
                else -> context.resources.getQuantityString(R.plurals.widget_urgent_count, urgentCount, urgentCount)
            }
            val urgentClick = when {
                needsWallpaperUpdate || needsLineUp -> {
                    val anchor = when (bucket) {
                        SizeBucket.SMALL -> WidgetAnchor.BOTTOM_FULL
                        SizeBucket.WIDE -> WidgetAnchor.WIDE_LEFT_BOTTOM
                        SizeBucket.TALL, SizeBucket.LARGE -> WidgetAnchor.BELOW_HEADER
                    }
                    setupIntent(context, widgetId, anchor, estWPx, estHPx, 40)
                }
                else -> openMainIntent(
                    context,
                    MainActivity.ACTION_SHOW_URGENT,
                    widgetId,
                    if (bucket == SizeBucket.WIDE) WidgetAnchor.WIDE_LEFT_BOTTOM else WidgetAnchor.BOTTOM_FULL,
                    estWPx,
                    estHPx,
                    4,
                )
            }

            if (bucket == SizeBucket.LARGE && (needsLineUp || needsWallpaperUpdate)) {
                rv.setViewVisibility(R.id.widget_align_banner, View.VISIBLE)
                rv.setTextViewText(R.id.widget_align_banner, urgentText)
                rv.setColorStateList(R.id.widget_align_banner, "setTextColor", inkRes)
                rv.setOnClickPendingIntent(R.id.widget_align_banner, urgentClick)

                val realUrgent = if (urgentCount == 0) context.getString(R.string.widget_no_urgent)
                else context.resources.getQuantityString(R.plurals.widget_urgent_count, urgentCount, urgentCount)
                rv.setTextViewText(R.id.widget_urgent, realUrgent)
                rv.setContentDescription(R.id.widget_urgent, context.getString(R.string.widget_open_urgent, realUrgent))
                rv.setOnClickPendingIntent(
                    R.id.widget_urgent,
                    openMainIntent(context, MainActivity.ACTION_SHOW_URGENT, widgetId, WidgetAnchor.TOP_FULL, estWPx, estHPx, 4),
                )
            } else {
                if (bucket == SizeBucket.LARGE) rv.setViewVisibility(R.id.widget_align_banner, View.GONE)
                rv.setTextViewText(R.id.widget_urgent, urgentText)
                rv.setContentDescription(
                    R.id.widget_urgent,
                    if (needsLineUp || needsWallpaperUpdate) urgentText else context.getString(R.string.widget_open_urgent, urgentText),
                )
                rv.setOnClickPendingIntent(R.id.widget_urgent, urgentClick)
            }

            styleActionControls(rv, bucket, widthDp, heightDp, inkRes)

            if (bucket == SizeBucket.SMALL) return rv

            // 3. Header + setup gear (Wide, Tall, Large)
            val folderName = config.folderId?.let { fid -> folders.firstOrNull { it.id == fid }?.name }
                ?: context.getString(R.string.widget_all_notes)
            rv.setTextViewText(R.id.widget_header_title, folderName)
            rv.setColorStateList(R.id.widget_header_title, "setTextColor", inkRes)
            rv.setColorStateList(R.id.widget_urgent, "setTextColor", inkRes)
            rv.setColorStateList(R.id.widget_setup_icon, "setImageTintList", inkRes)
            rv.setOnClickPendingIntent(
                R.id.widget_setup_btn,
                setupIntent(context, widgetId, WidgetAnchor.TOP_RIGHT, estWPx, estHPx, 41),
            )

            // 4. Size-specific note / due / to-do content
            val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
            when (bucket) {
                SizeBucket.WIDE -> {
                    val maxRows = if (heightDp >= 180 && fontScale <= 1.15f) 3 else 2
                    populateNoteRows(context, rv, widgetId, notes.take(maxRows), config.hideNoteText, inkRes, mutedRes, cardBgRes, estWPx, estHPx, WidgetAnchor.IGNORE)
                }
                SizeBucket.TALL -> {
                    val rowDp = 56f * fontScale
                    val maxRows = ((heightDp - 140f) / rowDp).toInt().coerceIn(2, 5)
                    populateNoteRows(context, rv, widgetId, notes.take(maxRows), config.hideNoteText, inkRes, mutedRes, cardBgRes, estWPx, estHPx, WidgetAnchor.IGNORE)
                }
                SizeBucket.LARGE -> {
                    populateLargeWidget(
                        context = context,
                        rv = rv,
                        widgetId = widgetId,
                        heightDp = heightDp,
                        hasBanner = needsLineUp || needsWallpaperUpdate,
                        notes = notes,
                        hideText = config.hideNoteText,
                        inkRes = inkRes,
                        mutedRes = mutedRes,
                        cardBgRes = cardBgRes,
                        estWPx = estWPx,
                        estHPx = estHPx,
                    )
                }
                SizeBucket.SMALL -> Unit
            }

            return rv
        }

        private fun isNightConfig(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        private fun styleActionControls(
            rv: RemoteViews,
            bucket: SizeBucket,
            widthDp: Int,
            heightDp: Int,
            inkRes: Int,
        ) {
            val textSp = when (bucket) {
                SizeBucket.SMALL -> when {
                    widthDp >= 180 && heightDp >= 164 -> 14f
                    else -> 13f
                }
                SizeBucket.WIDE -> if (heightDp >= 180) 14f else 12.5f
                SizeBucket.TALL -> 13f
                SizeBucket.LARGE -> 14f
            }
            for (label in intArrayOf(R.id.widget_write_label, R.id.widget_voice_label, R.id.widget_list_label, R.id.widget_urgent)) {
                rv.setTextViewTextSize(label, TypedValue.COMPLEX_UNIT_SP, textSp)
                rv.setColorStateList(label, "setTextColor", inkRes)
            }
            val iconDp = (textSp + 3f).coerceIn(15f, 20f)
            for (icon in intArrayOf(R.id.widget_write_icon, R.id.widget_voice_icon, R.id.widget_list_icon)) {
                rv.setViewLayoutWidth(icon, iconDp, TypedValue.COMPLEX_UNIT_DIP)
                rv.setViewLayoutHeight(icon, iconDp, TypedValue.COMPLEX_UNIT_DIP)
                rv.setColorStateList(icon, "setImageTintList", inkRes)
            }
        }

        private fun populateNoteRows(
            context: Context,
            rv: RemoteViews,
            widgetId: Int,
            notes: List<Note>,
            hideText: Boolean,
            inkRes: Int,
            mutedRes: Int,
            cardBgRes: Int,
            estWPx: Int,
            estHPx: Int,
            anchor: WidgetAnchor,
        ) {
            rv.removeAllViews(R.id.widget_notes_container)
            if (notes.isEmpty()) {
                rv.setViewVisibility(R.id.widget_empty_text, View.VISIBLE)
                rv.setColorStateList(R.id.widget_empty_text, "setTextColor", mutedRes)
                return
            }
            rv.setViewVisibility(R.id.widget_empty_text, View.GONE)
            notes.forEachIndexed { index, note ->
                val row = buildNoteRowRemoteViews(context, note, hideText, inkRes, mutedRes, cardBgRes)
                row.setOnClickPendingIntent(
                    R.id.widget_note_row,
                    openNoteIntent(context, note.id, widgetId, anchor, estWPx, estHPx, 100 + index),
                )
                rv.addView(R.id.widget_notes_container, row)
            }
        }

        private fun populateLargeWidget(
            context: Context,
            rv: RemoteViews,
            widgetId: Int,
            heightDp: Int,
            hasBanner: Boolean,
            notes: List<Note>,
            hideText: Boolean,
            inkRes: Int,
            mutedRes: Int,
            cardBgRes: Int,
            estWPx: Int,
            estHPx: Int,
        ) {
            // Open to-dos that can be ticked directly from the widget (keep compact so ListView + bar fit).
            rv.removeAllViews(R.id.widget_todos_container)
            val maxTodos = when {
                heightDp >= 390 && !hasBanner -> 2
                heightDp >= 310 -> 1
                else -> 0
            }
            val openTodos = if (maxTodos > 0) collectOpenTodos(notes, maxTodos) else emptyList()
            openTodos.forEachIndexed { i, todo ->
                val row = RemoteViews(context.packageName, R.layout.widget_todo_row)
                val label = if (hideText) context.getString(R.string.widget_hidden_note) else todo.text
                row.setTextViewText(R.id.widget_todo_text, label)
                row.setColorStateList(R.id.widget_todo_text, "setTextColor", inkRes)
                row.setTextViewText(R.id.widget_todo_sub, todo.noteTitle)
                row.setColorStateList(R.id.widget_todo_sub, "setTextColor", mutedRes)
                row.setColorStateList(R.id.widget_todo_check_icon, "setImageTintList", inkRes)
                row.setContentDescription(
                    R.id.widget_todo_check_hit,
                    context.getString(R.string.widget_tick_todo, todo.text),
                )
                row.setOnClickPendingIntent(
                    R.id.widget_todo_check_hit,
                    tickTodoBroadcast(context, widgetId, todo, 300 + i),
                )
                row.setOnClickPendingIntent(
                    R.id.widget_todo_open_hit,
                    openNoteIntent(context, todo.noteId, widgetId, WidgetAnchor.IGNORE, estWPx, estHPx, 400 + i),
                )
                rv.addView(R.id.widget_todos_container, row)
            }

            // Next due reminders first, then remaining notes in the scrollable ListView.
            val dueNotes = notes.filter { it.dueAt != null }.sortedBy { it.dueAt!! }
            val dueIds = dueNotes.mapTo(HashSet()) { it.id }
            val otherNotes = notes.filter { it.id !in dueIds }.take(25)
            val orderedNotes = dueNotes.take(3) + otherNotes

            if (orderedNotes.isEmpty() && openTodos.isEmpty()) {
                rv.setViewVisibility(R.id.widget_notes_list, View.GONE)
                rv.setViewVisibility(R.id.widget_empty_text, View.VISIBLE)
                rv.setColorStateList(R.id.widget_empty_text, "setTextColor", mutedRes)
            } else {
                rv.setViewVisibility(R.id.widget_empty_text, View.GONE)
                rv.setViewVisibility(R.id.widget_notes_list, View.VISIBLE)

                val builder = RemoteViews.RemoteCollectionItems.Builder()
                orderedNotes.forEachIndexed { idx, note ->
                    val isDue = note.dueAt != null && idx < dueNotes.size.coerceAtMost(3)
                    val dueAt = note.dueAt
                    val itemRv = buildNoteRowRemoteViews(
                        context = context,
                        note = note,
                        hideText = hideText,
                        inkRes = inkRes,
                        mutedRes = mutedRes,
                        cardBgRes = cardBgRes,
                        overrideTime = if (isDue && dueAt != null) "Due ${formatShortDateTime(dueAt)}" else null,
                    )
                    val fillIn = Intent().putExtra(NoteReminders.EXTRA_NOTE_ID, note.id)
                    itemRv.setOnClickFillInIntent(R.id.widget_note_row, fillIn)
                    builder.addItem(note.id.hashCode().toLong() xor idx.toLong(), itemRv)
                }
                builder.setViewTypeCount(1)
                rv.setRemoteAdapter(R.id.widget_notes_list, builder.build())
                rv.setPendingIntentTemplate(
                    R.id.widget_notes_list,
                    openNoteTemplateIntent(context, widgetId, estWPx, estHPx),
                )
            }
        }

        private fun buildNoteRowRemoteViews(
            context: Context,
            note: Note,
            hideText: Boolean,
            inkRes: Int,
            mutedRes: Int,
            cardBgRes: Int,
            overrideTime: String? = null,
        ): RemoteViews {
            val row = RemoteViews(context.packageName, R.layout.widget_note_item)
            row.setInt(R.id.widget_note_row, "setBackgroundResource", cardBgRes)
            row.setTextViewText(R.id.widget_note_title, noteTitleText(note))
            row.setColorStateList(R.id.widget_note_title, "setTextColor", inkRes)
            row.setTextViewText(R.id.widget_note_time, overrideTime ?: formatNoteTime(note.updatedAt))
            row.setColorStateList(R.id.widget_note_time, "setTextColor", mutedRes)

            val preview = if (hideText) "" else notePreviewLine(note)
            if (preview.isBlank()) {
                row.setViewVisibility(R.id.widget_note_preview, View.GONE)
            } else {
                row.setViewVisibility(R.id.widget_note_preview, View.VISIBLE)
                row.setTextViewText(R.id.widget_note_preview, preview)
                row.setColorStateList(R.id.widget_note_preview, "setTextColor", mutedRes)
            }
            return row
        }

        private fun noteTitleText(note: Note): String {
            val base = note.title.ifBlank { note.type.label }
            return if (note.pinned) "\uD83D\uDCCC $base" else base
        }

        private fun notePreviewLine(note: Note): String {
            return when (note.type) {
                NoteType.CHECKLIST, NoteType.TODO -> {
                    val items = Checklist.parse(note.body)
                    val (done, total) = Checklist.progress(items)
                    val next = items.firstOrNull { !it.done }?.text
                    when {
                        total == 0 -> ""
                        next != null -> "$done/$total · $next"
                        else -> "$done/$total done"
                    }
                }
                NoteType.BUDGET -> {
                    val b = Budget.fromJson(note.data)
                    "${b.currency} ${b.balance.toPlainString()} left"
                }
                NoteType.ITINERARY -> {
                    val stops = Itinerary.fromJson(note.data).sorted()
                    stops.firstOrNull()?.place ?: ""
                }
                NoteType.DIARY -> {
                    val mood = Diary.mood(note.data)?.label
                    val first = firstLine(note.body)
                    listOfNotNull(mood, first.takeIf { it.isNotBlank() }).joinToString(" · ")
                }
                NoteType.MARKDOWN -> firstLine(Markdown.plain(note.body))
                NoteType.VOICE -> firstLine(note.body).ifBlank { if (note.audioFile != null) "Voice recording" else "" }
                NoteType.TEXT -> firstLine(note.body)
            }
        }

        private fun firstLine(text: String): String =
            text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""

        private fun collectOpenTodos(notes: List<Note>, limit: Int): List<OpenTodo> {
            val out = ArrayList<OpenTodo>(limit)
            for (note in notes) {
                if (note.type != NoteType.TODO && note.type != NoteType.CHECKLIST) continue
                val items = Checklist.parse(note.body)
                items.forEachIndexed { idx, item ->
                    if (!item.done && item.text.isNotBlank()) {
                        out += OpenTodo(note.id, note.title.ifBlank { note.type.label }, idx, item.text)
                        if (out.size >= limit) return out
                    }
                }
            }
            return out
        }

        private suspend fun toggleTodoItem(
            context: Context,
            noteId: String,
            index: Int,
            expectedText: String?,
        ) {
            val repo = context.app.repo
            val note = repo.get(noteId) ?: return
            val items = Checklist.parse(note.body).toMutableList()
            val targetIdx = when {
                index in items.indices && (expectedText == null || items[index].text == expectedText) -> index
                expectedText != null -> items.indexOfFirst { !it.done && it.text == expectedText }
                else -> -1
            }
            if (targetIdx !in items.indices) return
            items[targetIdx] = items[targetIdx].copy(done = !items[targetIdx].done)
            repo.save(note.copy(body = Checklist.serialize(items)))
        }

        private fun formatNoteTime(millis: Long): String {
            val dt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            return dt.format(
                if (dt.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                else DateTimeFormatter.ofPattern("d MMM")
            )
        }

        private fun formatShortDateTime(millis: Long): String {
            val dt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
            return dt.format(
                if (dt.toLocalDate() == LocalDate.now()) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                else DateTimeFormatter.ofPattern("d MMM, HH:mm")
            )
        }

        private fun widgetRequestCode(widgetId: Int, slot: Int): Int =
            ((widgetId.coerceAtLeast(0) and 0xFFFF) shl 10) or (slot and 0x3FF)

        private fun Intent.withWidgetMeta(
            widgetId: Int,
            anchor: WidgetAnchor,
            estWPx: Int,
            estHPx: Int,
            tag: String,
        ): Intent = apply {
            data = "quasar://widget/$widgetId/$tag".toUri()
            putExtra(WidgetPrefs.EXTRA_WIDGET_ID, widgetId)
            putExtra(WidgetPrefs.EXTRA_ANCHOR, anchor.name)
            putExtra(WidgetPrefs.EXTRA_EST_W, estWPx)
            putExtra(WidgetPrefs.EXTRA_EST_H, estHPx)
        }

        private fun captureIntent(
            context: Context,
            widgetId: Int,
            anchor: WidgetAnchor,
            estWPx: Int,
            estHPx: Int,
            slot: Int,
        ): PendingIntent = PendingIntent.getActivity(
            context,
            widgetRequestCode(widgetId, slot),
            Intent(context, QuickCaptureActivity::class.java)
                .putExtra(QuickCaptureActivity.EXTRA_MODE, QuickCaptureActivity.MODE_TEXT)
                .withWidgetMeta(widgetId, anchor, estWPx, estHPx, "write_$slot")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun voiceIntent(context: Context, widgetId: Int): PendingIntent =
            PendingIntent.getActivity(
                context,
                widgetRequestCode(widgetId, 2),
                Intent().setClassName(context, "dev.localnotes.voice.VoiceCaptureActivity")
                    .setData("quasar://widget/$widgetId/voice".toUri())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        private fun openMainIntent(
            context: Context,
            action: String,
            widgetId: Int,
            anchor: WidgetAnchor,
            estWPx: Int,
            estHPx: Int,
            slot: Int,
        ): PendingIntent = PendingIntent.getActivity(
            context,
            widgetRequestCode(widgetId, slot),
            Intent(context, MainActivity::class.java)
                .setAction(action)
                .withWidgetMeta(widgetId, anchor, estWPx, estHPx, "main_$slot")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun openNoteIntent(
            context: Context,
            noteId: String,
            widgetId: Int,
            anchor: WidgetAnchor,
            estWPx: Int,
            estHPx: Int,
            slot: Int,
        ): PendingIntent = PendingIntent.getActivity(
            context,
            widgetRequestCode(widgetId, slot),
            Intent(context, MainActivity::class.java)
                .setAction(NoteReminders.ACTION_OPEN_NOTE)
                .putExtra(NoteReminders.EXTRA_NOTE_ID, noteId)
                .withWidgetMeta(widgetId, anchor, estWPx, estHPx, "note_$slot")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun openNoteTemplateIntent(
            context: Context,
            widgetId: Int,
            estWPx: Int,
            estHPx: Int,
        ): PendingIntent = PendingIntent.getActivity(
            context,
            widgetRequestCode(widgetId, 500),
            Intent(context, MainActivity::class.java)
                .setAction(NoteReminders.ACTION_OPEN_NOTE)
                .withWidgetMeta(widgetId, WidgetAnchor.IGNORE, estWPx, estHPx, "note_list")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun setupIntent(
            context: Context,
            widgetId: Int,
            anchor: WidgetAnchor,
            estWPx: Int,
            estHPx: Int,
            slot: Int,
        ): PendingIntent = PendingIntent.getActivity(
            context,
            widgetRequestCode(widgetId, slot),
            Intent(context, WidgetSetupActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .withWidgetMeta(widgetId, anchor, estWPx, estHPx, "setup_$slot")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun tickTodoBroadcast(
            context: Context,
            widgetId: Int,
            todo: OpenTodo,
            slot: Int,
        ): PendingIntent = PendingIntent.getBroadcast(
            context,
            widgetRequestCode(widgetId, slot),
            Intent(context, QuickNoteWidget::class.java)
                .setAction(ACTION_TICK_TODO)
                .setData("quasar://widget/$widgetId/tick/${todo.noteId}/${todo.itemIndex}".toUri())
                .putExtra(EXTRA_NOTE_ID, todo.noteId)
                .putExtra(EXTRA_TODO_INDEX, todo.itemIndex)
                .putExtra(EXTRA_TODO_TEXT, todo.text),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Call after notes, settings, or wallpaper change so all active widgets stay up to date. */
        fun refresh(context: Context) = refreshAll(context)

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, QuickNoteWidget::class.java))
            if (ids.isNotEmpty()) updateWidgets(context, manager, ids)
        }
    }
}
