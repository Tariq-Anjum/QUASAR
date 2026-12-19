package dev.localnotes.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import dev.localnotes.core.model.NoteType
import dev.localnotes.ui.theme.*

val Bar = RoundedCornerShape(32.dp)
val Tile = RoundedCornerShape(22.dp)

@Composable
fun glassSelectionColor() = LocalGlass.current.run {
    if (solid) on else on.copy(alpha = .84f)
}

@Composable
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(24.dp),
    backdrop: LayerBackdrop? = null,
    active: Boolean = false,
    dock: Boolean = false,
): Modifier {
    val g = LocalGlass.current
    val edge = Brush.linearGradient(0f to g.rim, .45f to g.low, .70f to g.low, 1f to g.rim)
    val scene = backdrop ?: LocalScene.current
    val fill = when {
        active -> glassSelectionColor()
        dock && !g.solid -> if (g.dark) Color.Black.copy(alpha = .56f) else Color.White.copy(alpha = .60f)
        backdrop == null -> g.fill
        else -> g.raised
    }
    val compactLens = backdrop == null || dock
    val framed = border(BorderStroke(.75.dp, edge), shape).clip(shape)
    if (g.solid || scene == null) return framed.background(fill)
    return framed.drawBackdrop(
        scene, { shape }, effects = {
            vibrancy()
            if (compactLens) lens(9.dp.toPx(), 12.dp.toPx()) else lens(14.dp.toPx(), 22.dp.toPx())
        },
        shadow = null, highlight = null,
        onDrawSurface = {
            // Keep bright scrolling text from showing through the controls.
            if (g.dark && !compactLens) drawRect(g.sky.first().copy(alpha = .52f))
            drawRect(fill)
        },
    )
}

@Composable
fun Modifier.press(onClick: () -> Unit, onHold: (() -> Unit)? = null): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val factor by animateFloatAsState(if (pressed) .97f else 1f, spring(.68f, 560f))
    return graphicsLayer { scaleX = factor; scaleY = factor }
        .combinedClickable(source, LocalIndication.current, role = Role.Button,
            onLongClickLabel = if (onHold != null) "More options" else null, onLongClick = onHold, onClick = onClick)
}

@Composable
fun RoundButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).glass(CircleShape, active = active).press(onClick), Alignment.Center) {
        Icon(icon, label, tint = if (active) LocalGlass.current.onInk else LocalGlass.current.ink)
    }
}

@Composable
fun BadgeIcon(type: NoteType) {
    Box(Modifier.size(42.dp).background(type.accent(), RoundedCornerShape(15.dp)), Alignment.Center) {
        Icon(type.icon, type.label, tint = LocalGlass.current.badgeInk)
    }
}

@Composable
fun Choice(label: String, chosen: Boolean, click: () -> Unit) {
    Text(label, Modifier.heightIn(min = 48.dp).semantics { selected = chosen }
        .glass(Bar, active = chosen).press(click).padding(horizontal = 16.dp, vertical = 14.dp),
        style = MaterialTheme.typography.labelLarge,
        color = if (chosen) LocalGlass.current.onInk else LocalGlass.current.ink)
}

@Composable
fun plainField() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
    focusedPlaceholderColor = LocalGlass.current.muted, unfocusedPlaceholderColor = LocalGlass.current.muted,
)

@Composable
fun GlassDialog(
    onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    title: @Composable () -> Unit, text: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit = {},
    properties: DialogProperties = DialogProperties(),
) {
    Dialog(onDismissRequest, properties = properties) {
        CompositionLocalProvider(LocalScene provides null) {
            val glass = LocalGlass.current
            val panel = Modifier.imePadding().clip(Bar)
            val base = if (glass.showWallpaper) panel.background(glass.surface.copy(alpha = .92f)) else panel.wallpaper()
            Column(base.glass(Bar)
                .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                text()
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}
