package dev.localnotes.widget

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.core.content.edit
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class WidgetAnchor {
    FULL,
    TOP_FULL,
    BELOW_HEADER,
    BOTTOM_FULL,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_CENTER,
    BOTTOM_RIGHT,
    WIDE_LEFT_TOP,
    WIDE_LEFT_BOTTOM,
    IGNORE,
}

data class WidgetConfig(
    val widgetId: Int,
    val bounds: Rect? = null,
    val folderId: String? = null,
    val hideNoteText: Boolean = false,
    val blurredHere: Boolean = false,
    val pageScroll: Float = 0.5f,
    val nudgeX: Int = 0,
    val nudgeY: Int = 0,
)

object WidgetPrefs {
    private const val PREFS = "widget_prefs"
    private const val FILE_WALLPAPER = "widget_wallpaper.jpg"

    const val EXTRA_WIDGET_ID = "dev.localnotes.widget.WIDGET_ID"
    const val EXTRA_ANCHOR = "dev.localnotes.widget.ANCHOR"
    const val EXTRA_EST_W = "dev.localnotes.widget.EST_W"
    const val EXTRA_EST_H = "dev.localnotes.widget.EST_H"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun wallpaperFile(context: Context): File = File(context.filesDir, FILE_WALLPAPER)

    fun hasWallpaper(context: Context): Boolean = wallpaperFile(context).let { it.isFile && it.length() > 0 }

    fun isWallpaperStale(context: Context): Boolean =
        hasWallpaper(context) && prefs(context).getBoolean("wp_stale", false)

    fun setWallpaperStale(context: Context, stale: Boolean) {
        prefs(context).edit { putBoolean("wp_stale", stale) }
    }

    /** Captures a lightweight signature (id + colors) of the phone's current wallpaper without reading pixels. */
    fun systemWallpaperSignature(context: Context): Pair<Int, String> = runCatching {
        val wm = WallpaperManager.getInstance(context)
        val id = wm.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        val sig = colors?.toSig().orEmpty()
        id to sig
    }.getOrDefault(-1 to "")

    private fun WallpaperColors.toSig(): String =
        "${primaryColor.toArgb()}_${secondaryColor?.toArgb() ?: 0}_${tertiaryColor?.toArgb() ?: 0}_$colorHints"

    /**
     * Checks whether the system wallpaper changed since the user picked their picture.
     * Returns true if a change was newly detected.
     */
    fun checkWallpaperChanged(context: Context): Boolean {
        if (!hasWallpaper(context)) return false
        val p = prefs(context)
        val savedId = p.getInt("wp_sys_id", -1)
        val savedSig = p.getString("wp_sys_colors", "") ?: ""
        if (savedId == -1 && savedSig.isEmpty()) return false
        val (curId, curSig) = systemWallpaperSignature(context)
        if (curId == -1 && curSig.isEmpty()) return false
        val changed = (savedId != -1 && curId != -1 && curId != savedId) ||
            (savedSig.isNotEmpty() && curSig.isNotEmpty() && curSig != savedSig)
        if (changed && !p.getBoolean("wp_stale", false)) {
            p.edit { putBoolean("wp_stale", true) }
            return true
        }
        return false
    }

    fun screenSizePx(context: Context): Pair<Int, Int> {
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
        } else null
        return if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            bounds.width() to bounds.height()
        } else {
            val dm = context.resources.displayMetrics
            dm.widthPixels.coerceAtLeast(720) to dm.heightPixels.coerceAtLeast(1280)
        }
    }

    /**
     * Decodes a picked photo-picker image into a private, screen-height-scaled copy
     * (preserving extra width if panoramic for launcher page scrolling).
     */
    fun savePickedWallpaper(context: Context, uri: Uri): Boolean {
        return runCatching {
            val (screenW, screenH) = screenSizePx(context)
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val srcW = info.size.width.coerceAtLeast(1)
                val srcH = info.size.height.coerceAtLeast(1)
                val scale = max(screenW.toFloat() / srcW, screenH.toFloat() / srcH)
                val targetW = (srcW * scale).roundToInt().coerceIn(1, screenW * 3)
                val targetH = (srcH * scale).roundToInt().coerceIn(1, screenH * 2)
                decoder.setTargetSize(targetW, targetH)
            }
            val tmp = File(context.filesDir, "$FILE_WALLPAPER.tmp")
            FileOutputStream(tmp).use { out ->
                decoded.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            val w = decoded.width
            val h = decoded.height
            decoded.recycle()
            tmp.renameTo(wallpaperFile(context))
            val (sysId, sysSig) = systemWallpaperSignature(context)
            prefs(context).edit {
                putInt("wp_img_w", w)
                putInt("wp_img_h", h)
                putInt("wp_sys_id", sysId)
                putString("wp_sys_colors", sysSig)
                putBoolean("wp_stale", false)
            }
            true
        }.getOrDefault(false)
    }

    fun loadWallpaperBitmap(context: Context): Bitmap? {
        val f = wallpaperFile(context)
        if (!f.isFile || f.length() == 0L) return null
        return runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull()
    }

    fun get(context: Context, widgetId: Int): WidgetConfig {
        val p = prefs(context)
        val k = "w_${widgetId}_"
        val bounds = if (p.getBoolean("${k}has_bounds", false)) {
            Rect(
                p.getInt("${k}l", 0),
                p.getInt("${k}t", 0),
                p.getInt("${k}r", 0),
                p.getInt("${k}b", 0),
            ).takeIf { it.width() > 20 && it.height() > 20 }
        } else null
        return WidgetConfig(
            widgetId = widgetId,
            bounds = bounds,
            folderId = p.getString("${k}folder", null),
            hideNoteText = p.getBoolean("${k}hide_text", false),
            blurredHere = p.getBoolean("${k}blurred", false),
            pageScroll = p.getFloat("${k}scroll", 0.5f).coerceIn(0f, 1f),
            nudgeX = p.getInt("${k}nx", 0),
            nudgeY = p.getInt("${k}ny", 0),
        )
    }

    fun update(context: Context, widgetId: Int, change: (WidgetConfig) -> WidgetConfig): WidgetConfig {
        val next = change(get(context, widgetId))
        val k = "w_${widgetId}_"
        prefs(context).edit {
            if (next.bounds != null) {
                putBoolean("${k}has_bounds", true)
                putInt("${k}l", next.bounds.left)
                putInt("${k}t", next.bounds.top)
                putInt("${k}r", next.bounds.right)
                putInt("${k}b", next.bounds.bottom)
            } else {
                putBoolean("${k}has_bounds", false)
            }
            if (next.folderId == null) remove("${k}folder") else putString("${k}folder", next.folderId)
            putBoolean("${k}hide_text", next.hideNoteText)
            putBoolean("${k}blurred", next.blurredHere)
            putFloat("${k}scroll", next.pageScroll.coerceIn(0f, 1f))
            putInt("${k}nx", next.nudgeX)
            putInt("${k}ny", next.nudgeY)
        }
        return next
    }

    fun delete(context: Context, widgetIds: IntArray) {
        if (widgetIds.isEmpty()) return
        val p = prefs(context)
        p.edit {
            for (id in widgetIds) {
                val prefix = "w_${id}_"
                p.all.keys.filter { it.startsWith(prefix) }.forEach { remove(it) }
            }
        }
    }

    /** Estimates widget pixel dimensions from AppWidgetManager options for fallback anchors. */
    fun estimateWidgetSizePx(context: Context, options: Bundle): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180).coerceAtLeast(100)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 168).coerceAtLeast(100)
        return (minW * density).roundToInt() to (maxH * density).roundToInt()
    }

    fun computeWidgetRect(
        sb: Rect,
        anchor: WidgetAnchor,
        estWidthPx: Int,
        estHeightPx: Int,
        padPx: Int,
    ): Rect {
        return when (anchor) {
            WidgetAnchor.FULL -> Rect(sb)
            WidgetAnchor.TOP_FULL -> {
                val w = (sb.width() + 2 * padPx).coerceAtLeast(estWidthPx)
                val l = sb.left - padPx
                val t = sb.top - padPx
                Rect(l, t, l + w, t + estHeightPx)
            }
            WidgetAnchor.BELOW_HEADER -> {
                val w = (sb.width() + 2 * padPx).coerceAtLeast(estWidthPx)
                val l = sb.left - padPx
                // Header row above the banner is 48dp tall (~sb.height()).
                val headerH = sb.height().coerceAtLeast(1)
                val t = sb.top - headerH - padPx
                Rect(l, t, l + w, t + estHeightPx)
            }
            WidgetAnchor.BOTTOM_FULL -> {
                val w = (sb.width() + 2 * padPx).coerceAtLeast(estWidthPx)
                val l = sb.left - padPx
                val b = sb.bottom + padPx
                Rect(l, b - estHeightPx, l + w, b)
            }
            WidgetAnchor.TOP_LEFT -> {
                val l = sb.left - padPx
                val t = sb.top - padPx
                Rect(l, t, l + estWidthPx, t + estHeightPx)
            }
            WidgetAnchor.TOP_RIGHT -> {
                val r = sb.right + padPx
                val t = sb.top - padPx
                Rect(r - estWidthPx, t, r, t + estHeightPx)
            }
            WidgetAnchor.BOTTOM_LEFT -> {
                val l = sb.left - padPx
                val b = sb.bottom + padPx
                Rect(l, b - estHeightPx, l + estWidthPx, b)
            }
            WidgetAnchor.BOTTOM_CENTER -> {
                val l = sb.centerX() - estWidthPx / 2
                val b = sb.bottom + padPx
                Rect(l, b - estHeightPx, l + estWidthPx, b)
            }
            WidgetAnchor.BOTTOM_RIGHT -> {
                val r = sb.right + padPx
                val b = sb.bottom + padPx
                Rect(r - estWidthPx, b - estHeightPx, r, b)
            }
            WidgetAnchor.WIDE_LEFT_TOP -> {
                val l = sb.left - padPx
                val t = sb.top - padPx
                Rect(l, t, l + estWidthPx, t + estHeightPx)
            }
            WidgetAnchor.WIDE_LEFT_BOTTOM -> {
                val l = sb.left - padPx
                val b = sb.bottom + padPx
                Rect(l, b - estHeightPx, l + estWidthPx, b)
            }
            WidgetAnchor.IGNORE -> Rect(0, 0, 0, 0)
        }
    }

    /**
     * Reads [Intent.getSourceBounds] when a widget click launches an activity and updates
     * that widget's saved screen rectangle if it moved or was unaligned.
     */
    fun recordBoundsFromIntent(context: Context, intent: Intent?): Int? {
        if (intent == null) return null
        val widgetId = intent.getIntExtra(EXTRA_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return null
        val anchorName = intent.getStringExtra(EXTRA_ANCHOR) ?: WidgetAnchor.FULL.name
        val anchor = runCatching { WidgetAnchor.valueOf(anchorName) }.getOrDefault(WidgetAnchor.FULL)
        if (anchor == WidgetAnchor.IGNORE) return widgetId
        val sb = intent.sourceBounds ?: return widgetId
        val density = context.resources.displayMetrics.density
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
        val (optW, optH) = estimateWidgetSizePx(context, options)
        val existing = get(context, widgetId).bounds
        val estW = intent.getIntExtra(EXTRA_EST_W, 0).takeIf { it > 40 } ?: existing?.width() ?: optW
        val estH = intent.getIntExtra(EXTRA_EST_H, 0).takeIf { it > 40 } ?: existing?.height() ?: optH
        val padPx = (8f * density).roundToInt()
        val rect = computeWidgetRect(sb, anchor, estW, estH, padPx)
        val changed = existing == null ||
            abs(existing.left - rect.left) > 3 ||
            abs(existing.top - rect.top) > 3 ||
            abs(existing.right - rect.right) > 3 ||
            abs(existing.bottom - rect.bottom) > 3
        if (changed) {
            update(context, widgetId) { it.copy(bounds = rect) }
            QuickNoteWidget.refresh(context)
        }
        return widgetId
    }

    /** Maps a widget rectangle in screen pixels onto the saved wallpaper bitmap coordinates. */
    fun mapScreenRectToWallpaper(
        widgetRect: Rect,
        screenW: Int,
        screenH: Int,
        imgW: Int,
        imgH: Int,
        pageScroll: Float,
        nudgeX: Int,
        nudgeY: Int,
    ): Rect {
        val sw = screenW.coerceAtLeast(1).toFloat()
        val sh = screenH.coerceAtLeast(1).toFloat()
        val iw = imgW.coerceAtLeast(1).toFloat()
        val ih = imgH.coerceAtLeast(1).toFloat()

        // Launcher scales wallpaper to fill screen (center-crop vertically, parallax horizontally if wider).
        val scale = max(sw / iw, sh / ih)
        val visibleWInImg = sw / scale
        val visibleHInImg = sh / scale
        val extraW = (iw - visibleWInImg).coerceAtLeast(0f)
        val extraH = (ih - visibleHInImg).coerceAtLeast(0f)
        val offsetX = extraW * pageScroll.coerceIn(0f, 1f)
        val offsetY = extraH * 0.5f

        val l = ((widgetRect.left + nudgeX) / scale + offsetX).roundToInt().coerceIn(0, imgW - 2)
        val t = ((widgetRect.top + nudgeY) / scale + offsetY).roundToInt().coerceIn(0, imgH - 2)
        val r = ((widgetRect.right + nudgeX) / scale + offsetX).roundToInt().coerceIn(l + 2, imgW)
        val b = ((widgetRect.bottom + nudgeY) / scale + offsetY).roundToInt().coerceIn(t + 2, imgH)
        return Rect(l, t, r, b)
    }
}
