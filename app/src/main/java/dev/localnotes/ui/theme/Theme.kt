package dev.localnotes.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.view.WindowManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.AppSettings
import dev.localnotes.data.GlassMood
import dev.localnotes.data.ThemeMode

data class GlassPalette(val dark: Boolean, val solid: Boolean, val sky: List<Color>, val showWallpaper: Boolean) {
    val scrim = sky.first().copy(alpha = .68f)
    val badgeInk = Color(0xFF17122B)
    val surface = if (dark) Color(0xFF161C30) else Color.White
    val fill = when {
        solid -> surface
        showWallpaper && dark -> Color.Black.copy(alpha = .16f)
        showWallpaper -> Color.White.copy(alpha = .32f)
        else -> Color.White.copy(alpha = if (dark) .10f else .52f)
    }
    val raised = if (solid) surface else Color.White.copy(alpha = if (dark) .16f else .72f)
    val rim = Color.White.copy(alpha = if (dark) .42f else .95f)
    val low = if (dark) Color.White.copy(alpha = .12f) else Color(0xFF463278).copy(alpha = .22f)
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

@Composable
fun GlassBackground(content: @Composable () -> Unit) {
    val glass = LocalGlass.current
    val window = LocalActivity.current!!.window
    DisposableEffect(window, glass.showWallpaper) {
        val flag = WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
        if (glass.showWallpaper) window.addFlags(flag)
        onDispose { if (glass.showWallpaper) window.clearFlags(flag) }
    }
    // Android composites the user's wallpaper outside the app's drawing layer.
    val scene = if (glass.solid || glass.showWallpaper) null else rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
        val background = Modifier.fillMaxSize()
        Box(if (scene == null) background.wallpaper() else background.layerBackdrop(scene).wallpaper())
        CompositionLocalProvider(LocalScene provides scene, content = content)
    }
}

@Composable
fun Modifier.wallpaper(): Modifier {
    val glass = LocalGlass.current
    if (glass.showWallpaper) return background(glass.surface.copy(alpha = .64f))
    val sky = glass.sky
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
fun GlassTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val dark = when (settings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val solid = systemSolid() || settings.solid
    val glass = GlassPalette(dark, solid, sky(settings.mood, dark), !solid && settings.mood == GlassMood.WALLPAPER)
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
