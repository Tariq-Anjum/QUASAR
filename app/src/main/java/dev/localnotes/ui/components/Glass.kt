package dev.localnotes.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import dev.localnotes.core.model.NoteType
import dev.localnotes.ui.theme.LocalGlass
import dev.localnotes.ui.theme.LocalScene
import dev.localnotes.ui.theme.accent
import dev.localnotes.ui.theme.wallpaper
import kotlin.math.roundToInt

val Bar = RoundedCornerShape(32.dp)
val Tile = RoundedCornerShape(22.dp)

@Composable
fun glassSelectionColor() = LocalGlass.current.run {
    if (solid) on else on.copy(alpha = .86f)
}

@Composable
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(24.dp),
    backdrop: LayerBackdrop? = null,
    active: Boolean = false,
    dock: Boolean = false,
    frosted: Boolean = false,
): Modifier {
    val g = LocalGlass.current
    val scene = backdrop ?: LocalScene.current
    val fill = when {
        active -> glassSelectionColor()
        frosted -> g.frostedFill
        dock && !g.solid -> if (g.dark) Color(0xFF101526).copy(alpha = .86f) else Color.White.copy(alpha = .90f)
        backdrop == null -> g.fill
        else -> g.raised
    }
    val compactLens = backdrop == null || dock
    val clipped = clip(shape)
    if (g.solid) return clipped.background(fill)
    if (scene == null) {
        return clipped.background(fill).lensBevel(shape, g.rim, g.shade)
    }
    val blurDp = when {
        frosted -> 36.dp
        backdrop != null && !dock -> 24.dp
        else -> 0.dp
    }
    return clipped.drawBackdrop(
        scene,
        { shape },
        effects = {
            vibrancy()
            if (blurDp > 0.dp) blur(blurDp.toPx())
            if (compactLens) lens(9.dp.toPx(), 12.dp.toPx()) else lens(14.dp.toPx(), 22.dp.toPx())
        },
        shadow = null,
        highlight = {
            Highlight(
                width = 1.dp,
                blurRadius = 2.dp,
                alpha = if (g.dark) .50f else .70f,
                style = HighlightStyle.Ambient,
            )
        },
        onDrawSurface = {
            if (frosted) {
                drawRect(fill)
            } else {
                if (g.dark && !compactLens) drawRect(g.sky.first().copy(alpha = .52f))
                drawRect(fill)
            }
        },
    )
}

/**
 * Draws a directional top-left highlight and bottom-right shade along the rounded rim
 * without a uniform white outline, matching the widget's lens glass edge.
 */
private fun Modifier.lensBevel(shape: Shape, rim: Color, shade: Color): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val strokePx = 1.25.dp.toPx()
    val brush = Brush.linearGradient(
        0f to rim,
        .36f to Color.Transparent,
        .64f to Color.Transparent,
        1f to shade,
        start = Offset.Zero,
        end = Offset(size.width, size.height),
    )
    onDrawWithContent {
        drawContent()
        drawOutline(outline, brush, style = Stroke(width = strokePx))
    }
}

@Composable
fun Modifier.press(onClick: () -> Unit, onHold: (() -> Unit)? = null): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val factor by animateFloatAsState(if (pressed) .97f else 1f, spring(.68f, 560f))
    return graphicsLayer { scaleX = factor; scaleY = factor }
        .combinedClickable(
            source,
            LocalIndication.current,
            role = Role.Button,
            onLongClickLabel = if (onHold != null) "More options" else null,
            onLongClick = onHold,
            onClick = onClick,
        )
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
    Text(
        label,
        Modifier.heightIn(min = 48.dp).semantics { selected = chosen }
            .glass(Bar, active = chosen).press(click).padding(horizontal = 16.dp, vertical = 14.dp),
        style = MaterialTheme.typography.labelLarge,
        color = if (chosen) LocalGlass.current.onInk else LocalGlass.current.ink,
    )
}

@Composable
fun plainField() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    focusedPlaceholderColor = LocalGlass.current.muted,
    unfocusedPlaceholderColor = LocalGlass.current.muted,
)

@Composable
fun GlassDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit = {},
    properties: DialogProperties = DialogProperties(),
) {
    Dialog(onDismissRequest, properties = properties) {
        val glass = LocalGlass.current
        val view = LocalView.current
        val blurPx = with(LocalDensity.current) { 32.dp.toPx().roundToInt().coerceAtLeast(1) }
        SideEffect {
            val win = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            if (glass.crossWindowBlur && !glass.solid) {
                win.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.attributes = win.attributes.apply { blurBehindRadius = blurPx }
            } else {
                win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.attributes = win.attributes.apply { blurBehindRadius = 0 }
            }
        }
        CompositionLocalProvider(LocalScene provides null) {
            val panel = Modifier.imePadding().clip(Bar)
            val base = if (glass.showWallpaper) panel else panel.wallpaper(frosted = true)
            Column(
                base.glass(Bar, frosted = true)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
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
