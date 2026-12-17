package dev.localnotes.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.localnotes.core.model.NoteType
import dev.localnotes.data.ThemeMode

/** Uses the colours of the phone's wallpaper (Material You), light or dark. */
@Composable
fun NotesTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val ctx = LocalContext.current
    MaterialTheme(
        colorScheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx),
        typography = Typography(),
        content = content,
    )
}

/** A soft accent colour for each kind of note, used on cards and chips. */
fun NoteType.accent(dark: Boolean): Color {
    val light = when (this) {
        NoteType.TEXT -> 0xFF8E9AAF
        NoteType.MARKDOWN -> 0xFF6C8EBF
        NoteType.CHECKLIST -> 0xFF5BAE7E
        NoteType.TODO -> 0xFFE0A030
        NoteType.DIARY -> 0xFFB07CC6
        NoteType.BUDGET -> 0xFF3FA796
        NoteType.ITINERARY -> 0xFFE07A5F
        NoteType.VOICE -> 0xFFD1495B
    }
    return Color(light).copy(alpha = if (dark) 0.85f else 1f)
}
