package dev.localnotes.ui.theme

import android.app.WallpaperColors
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import dev.localnotes.widget.WidgetPrefs
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.draw.blur
import androidx.compose.runtime.produceState
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.AppSettings
import dev.localnotes.data.GlassMood
import dev.localnotes.data.ThemeMode
import java.util.function.Consumer
import kotlin.math.roundToInt

data class GlassPalette(
    val dark: Boolean,
    val solid: Boolean,
    val sky: List<Color>,
    val showWallpaper: Boolean,
    val crossWindowBlur: Boolean = true,
    val wallpaperSupportsDarkText: Boolean = !dark,
) {
    val surface = if (dark) Color(0xFF14192B) else Color(0xFFF9FAFE)
    val scrim = when {
        solid || !crossWindowBlur -> surface.copy(alpha = .82f)
        showWallpaper -> surface.copy(alpha = .68f)
        else -> sky.first().copy(alpha = .76f)
    }
    val badgeInk = Color(0xFF17122B)
    val fill = when {
        solid -> surface
        showWallpaper && dark -> Color(0xFF101526).copy(alpha = .58f)
        showWallpaper -> Color(0xFFFAFBFD).copy(alpha = .66f)
        else -> Color.White.copy(alpha = if (dark) .12f else .56f)
    }
    val raised = when {
        solid -> surface
        !crossWindowBlur -> surface.copy(alpha = .96f)
        dark -> surface.copy(alpha = .84f)
        else -> surface.copy(alpha = .86f)
    }
    val frostedFill = when {
        solid -> surface
        !crossWindowBlur -> surface.copy(alpha = .97f)
        dark -> surface.copy(alpha = .50f)
        else -> surface.copy(alpha = .55f)
    }
    val rim = Color.White.copy(alpha = if (dark) .36f else .60f)
    val shade = Color.Black.copy(alpha = if (dark) .32f else .14f)
    val low = if (dark) Color.White.copy(alpha = .12f) else Color(0xFF463278).copy(alpha = .20f)
    val ink = if (dark) Color.White else Color(0xFF17122B)
    val muted = if (dark) Color(0xFFD9D3EA) else Color(0xFF453E5E)
    val on = if (dark) Color(0xFFF3EEFA) else Color(0xFF4B2E83)
    val onInk = if (dark) Color(0xFF4A3357) else Color.White
    val danger = if (dark) Color(0xFFFFCBD1) else Color(0xFFA01224)
}

val LocalGlass = staticCompositionLocalOf<GlassPalette> { error("Missing GlassTheme") }

@Composable
fun sky(mood: GlassMood, dark: Boolean): List<Color> {
    fun colors(a: Long, b: Long, c: Long, d: Long) = listOf(Color(a), Color(b), Color(c), Color(d))
    return when (mood) {
        GlassMood.AURORA -> if (dark) colors(0xFF080A1C, 0xFF1B2A6B, 0xFF4A1F6B, 0xFF651A4C)
            else colors(0xFFEEF0FB, 0xFFD6E0FF, 0xFFE6D8FB, 0xFFF8DFEE)
        GlassMood.BLOOM -> if (dark) colors(0xFF1A0718, 0xFF661A4D, 0xFF451D75, 0xFF6B2140)
            else colors(0xFFFFF0F7, 0xFFF9D3E8, 0xFFE9D2FB, 0xFFFFDDD8)
        GlassMood.MIST -> if (dark) colors(0xFF121417, 0xFF28323C, 0xFF37322F, 0xFF273533)
            else colors(0xFFF4F2EF, 0xFFE2E6EA, 0xFFE9E3DC, 0xFFDDE3E0)
        GlassMood.MONO -> if (dark) colors(0xFF07090F, 0xFF182034, 0xFF263250, 0xFF121829)
            else colors(0xFFF1F3F9, 0xFFDDE2F0, 0xFFCDD4E8, 0xFFE6EAF5)
        GlassMood.WALLPAPER -> {
            val ctx = LocalContext.current
            val scheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            with(scheme) { listOf(surface, primaryContainer, secondaryContainer, tertiaryContainer) }
        }
    }
}

val LocalScene = staticCompositionLocalOf<LayerBackdrop?> { null }

/**
 * Provides the window backdrop.
 * Home screen stays clear see-through in "My wallpaper" mode; inner pages and open sheets
 * enable real window background blur (with a near-solid fallback when blur is off).
 */
@Composable
fun GlassBackground(frosted: Boolean = false, content: @Composable () -> Unit) {
    val glass = LocalGlass.current
    val window = LocalActivity.current!!.window
    val blurPx = with(LocalDensity.current) { 48.dp.toPx().roundToInt().coerceAtLeast(1) }
    val wantWindowBlur = glass.showWallpaper && frosted && !glass.solid && glass.crossWindowBlur

    DisposableEffect(window, glass.showWallpaper) {
        val flag = WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
        if (glass.showWallpaper) window.addFlags(flag)
        onDispose { if (glass.showWallpaper) window.clearFlags(flag) }
    }
    SideEffect {
        // Blur behind the whole window: a background blur leaves the wallpaper sharp on the owner's vivo.
        val flag = WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        if (wantWindowBlur) window.addFlags(flag) else window.clearFlags(flag)
        window.attributes = window.attributes.apply { blurBehindRadius = if (wantWindowBlur) blurPx else 0 }
    }

    // Android composites the user's wallpaper outside the app's drawing layer.
    val scene = if (glass.solid || glass.showWallpaper) null else rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
        val background = Modifier.fillMaxSize()
        Box(
            if (scene == null) background.wallpaper(frosted)
            else background.layerBackdrop(scene).wallpaper(frosted),
        )
        if (glass.showWallpaper && frosted) FrostedPicture(glass)
        CompositionLocalProvider(LocalScene provides scene, content = content)
    }
}

/** Some phones (vivo) never blur the wallpaper behind an app, so inner pages frost the picture picked for the widget. */
@Composable
private fun FrostedPicture(glass: GlassPalette) {
    val ctx = LocalContext.current
    val picture by produceState<ImageBitmap?>(null) {
        value = withContext(Dispatchers.IO) {
            if (WidgetPrefs.isWallpaperStale(ctx)) null
            else BitmapFactory.decodeFile(WidgetPrefs.wallpaperFile(ctx).path, BitmapFactory.Options().apply { inSampleSize = 8 })
                ?.asImageBitmap()
        }
    }
    picture?.let {
        Image(it, null, Modifier.fillMaxSize().blur(40.dp), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(glass.surface.copy(alpha = .45f)))
    }
}

@Composable
fun Modifier.wallpaper(frosted: Boolean = false): Modifier {
    val glass = LocalGlass.current
    if (glass.showWallpaper) {
        val alpha = when {
            glass.solid -> 1f
            frosted && !glass.crossWindowBlur -> .97f
            frosted -> .58f
            // Clear home screen: keep wallpaper sharp, add only enough veil if wallpaper brightness opposes theme.
            glass.dark != glass.wallpaperSupportsDarkText -> .14f
            else -> .34f
        }
        return background(glass.surface.copy(alpha = alpha))
    }
    val sky = glass.sky
    val frostOverlay = when {
        !frosted -> 0f
        glass.solid -> 1f
        !glass.crossWindowBlur -> .94f
        else -> .74f
    }
    return drawWithCache {
        val radius = size.width * .9f * .7f
        fun glow(x: Float, y: Float, index: Int) = Offset(size.width * x, size.height * y).let { center ->
            center to Brush.radialGradient(listOf(sky[index], sky[index].copy(alpha = 0f)), center, radius)
        }
        val blue = glow(.10f, .25f, 1)
        val violet = glow(.95f, .45f, 2)
        val wine = glow(.60f, 1f, 3)
        onDrawBehind {
            drawRect(sky[0])
            fun patch(glow: Pair<Offset, Brush>, height: Float) {
                val (center, brush) = glow
                val ratio = size.height * height * .7f / radius
                scale(1f, ratio, center) {
                    drawRect(brush, center - Offset(radius, radius), androidx.compose.ui.geometry.Size(radius * 2, radius * 2))
                }
            }
            patch(blue, .6f)
            patch(violet, .6f)
            patch(wine, .5f)
            if (frostOverlay > 0f) {
                drawRect(glass.surface.copy(alpha = frostOverlay))
            }
        }
    }
}

@Composable
private fun systemSolid(): Boolean {
    val ctx = LocalContext.current
    val power = ctx.getSystemService(PowerManager::class.java)!!
    val access = ctx.getSystemService(AccessibilityManager::class.java)!!
    val key = "high_text_contrast_enabled"
    fun highContrast() = if (Build.VERSION.SDK_INT >= 36) access.isHighContrastTextEnabled
        else Settings.Secure.getInt(ctx.contentResolver, key, 0) == 1
    var saver by remember { mutableStateOf(power.isPowerSaveMode) }
    var contrast by remember { mutableStateOf(highContrast()) }
    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { saver = power.isPowerSaveMode }
        }
        ctx.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { contrast = highContrast() }
        }
        if (Build.VERSION.SDK_INT >= 36) {
            val listener = AccessibilityManager.HighContrastTextStateChangeListener { contrast = it }
            access.addHighContrastTextStateChangeListener(ctx.mainExecutor, listener)
            onDispose {
                access.removeHighContrastTextStateChangeListener(listener)
                ctx.unregisterReceiver(receiver)
            }
        } else {
            ctx.contentResolver.registerContentObserver(Settings.Secure.getUriFor(key), false, observer)
            onDispose {
                ctx.contentResolver.unregisterContentObserver(observer)
                ctx.unregisterReceiver(receiver)
            }
        }
    }
    return saver || contrast
}

@Composable
private fun systemCrossWindowBlur(): Boolean {
    val ctx = LocalContext.current
    val wm = ctx.getSystemService(WindowManager::class.java)
    var enabled by remember { mutableStateOf(wm?.isCrossWindowBlurEnabled ?: false) }
    DisposableEffect(wm) {
        if (wm == null) return@DisposableEffect onDispose {}
        val listener = Consumer<Boolean> { enabled = it }
        wm.addCrossWindowBlurEnabledListener(ctx.mainExecutor, listener)
        onDispose { wm.removeCrossWindowBlurEnabledListener(listener) }
    }
    return enabled
}

@Composable
private fun systemWallpaperSupportsDarkText(fallback: Boolean): Boolean {
    val ctx = LocalContext.current
    val wm = remember(ctx) { WallpaperManager.getInstance(ctx) }
    fun readHint(): Boolean = runCatching {
        val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return@runCatching fallback
        (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
    }.getOrDefault(fallback)
    var supportsDark by remember(fallback) { mutableStateOf(readHint()) }
    DisposableEffect(wm, fallback) {
        val handler = Handler(Looper.getMainLooper())
        val listener = WallpaperManager.OnColorsChangedListener { colors, which ->
            if ((which and WallpaperManager.FLAG_SYSTEM) != 0) {
                supportsDark = if (colors != null) {
                    (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
                } else fallback
            }
        }
        runCatching { wm.addOnColorsChangedListener(listener, handler) }
        onDispose { runCatching { wm.removeOnColorsChangedListener(listener) } }
    }
    return supportsDark
}

@Composable
fun GlassTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val solid = systemSolid() || settings.solid
    val blurEnabled = systemCrossWindowBlur()
    val wallpaperDarkText = systemWallpaperSupportsDarkText(!dark)
    val glass = GlassPalette(
        dark = dark,
        solid = solid,
        sky = sky(settings.mood, dark),
        showWallpaper = !solid && settings.mood == GlassMood.WALLPAPER,
        crossWindowBlur = blurEnabled,
        wallpaperSupportsDarkText = wallpaperDarkText,
    )
    val view = LocalView.current
    val window = LocalActivity.current!!.window
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    val scheme = with(glass) {
        (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = on, onPrimary = onInk, secondaryContainer = on, onSecondaryContainer = onInk,
            primaryContainer = on, onPrimaryContainer = onInk, tertiary = on, tertiaryContainer = on, onTertiaryContainer = onInk, error = danger,
            background = sky.first(), onBackground = ink, surface = surface, onSurface = ink,
            surfaceVariant = surface, onSurfaceVariant = muted, outline = muted,
            surfaceContainer = surface, surfaceContainerHigh = surface, surfaceContainerHighest = surface,
        )
    }
    val type = Typography()
    val direction = TextDirection.Content
    val typography = type.copy(
        bodyMedium = type.bodyMedium.copy(textDirection = direction),
        bodySmall = type.bodySmall.copy(textDirection = direction),
        labelMedium = type.labelMedium.copy(textDirection = direction),
        labelLarge = type.labelLarge.copy(textDirection = direction),
        headlineLarge = type.headlineLarge.copy(textDirection = direction, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp),
        headlineSmall = type.headlineSmall.copy(textDirection = direction, fontWeight = FontWeight.Bold),
        titleMedium = type.titleMedium.copy(textDirection = direction, fontWeight = FontWeight.Bold, fontSize = 18.sp),
        bodyLarge = type.bodyLarge.copy(textDirection = direction, fontSize = 17.sp, lineHeight = 26.sp),
    )
    MaterialTheme(colorScheme = scheme, typography = typography) {
        CompositionLocalProvider(LocalGlass provides glass, LocalContentColor provides glass.ink, content = content)
    }
}

@Composable
fun NoteType.accent(): Color {
    val hue = when (this) {
        NoteType.TEXT -> 0xFF8E9AAF
        NoteType.MARKDOWN -> 0xFF6C8EBF
        NoteType.CHECKLIST -> 0xFF5BAE7E
        NoteType.TODO -> 0xFFE0A030
        NoteType.DIARY -> 0xFFB07CC6
        NoteType.BUDGET -> 0xFF3FA796
        NoteType.ITINERARY -> 0xFFE07A5F
        NoteType.VOICE -> 0xFFD1495B
    }
    return lerp(Color(hue), Color.White, .53f)
}
