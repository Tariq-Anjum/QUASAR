package dev.localnotes.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.localnotes.app
import dev.localnotes.core.model.Folder
import dev.localnotes.ui.components.Bar
import dev.localnotes.ui.components.Choice
import dev.localnotes.ui.components.RoundButton
import dev.localnotes.ui.components.glass
import dev.localnotes.ui.theme.GlassTheme
import dev.localnotes.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Small "Line up" & per-widget settings screen.
 * Lets the user pick their wallpaper picture once (via Photo Picker, no permissions),
 * adjust launcher page blur/scroll/nudge, choose a folder, and hide note text.
 */
class WidgetSetupActivity : ComponentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        }

        // Capture widget rectangle immediately if launched from a widget tap.
        WidgetPrefs.recordBoundsFromIntent(this, intent)

        val blurPx = (32f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = blurPx }

        setContent {
            val settings by app.settings.state.collectAsState()
            val folders by app.repo.observeFolders().collectAsState(initial = emptyList())
            GlassTheme(settings) {
                WidgetSetupSheet(
                    widgetId = widgetId,
                    folders = folders,
                    onDone = {
                        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
                            )
                        }
                        QuickNoteWidget.refresh(this)
                        finish()
                    },
                    onCancel = { finish() },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetSetupSheet(
    widgetId: Int,
    folders: List<Folder>,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val ctx = LocalContext.current
    val glass = LocalGlass.current
    val validWidget = widgetId != AppWidgetManager.INVALID_APPWIDGET_ID

    var config by remember(widgetId) {
        mutableStateOf(
            if (validWidget) WidgetPrefs.get(ctx, widgetId)
            else WidgetConfig(AppWidgetManager.INVALID_APPWIDGET_ID),
        )
    }
    var hasWallpaper by remember { mutableStateOf(WidgetPrefs.hasWallpaper(ctx)) }
    var stale by remember { mutableStateOf(WidgetPrefs.isWallpaperStale(ctx)) }
    var wallpaperVersion by remember { mutableIntStateOf(0) }
    var wallpaperBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pickBusy by remember { mutableStateOf(false) }

    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pickBusy = true
        (ctx as? ComponentActivity)?.lifecycleScope?.launch {
            val ok = withContext(Dispatchers.IO) { WidgetPrefs.savePickedWallpaper(ctx, uri) }
            if (ok) {
                hasWallpaper = true
                stale = false
                wallpaperVersion++
            }
            pickBusy = false
        }
    }

    LaunchedEffect(wallpaperVersion, hasWallpaper) {
        val loaded = if (hasWallpaper) withContext(Dispatchers.IO) { WidgetPrefs.loadWallpaperBitmap(ctx) } else null
        wallpaperBitmap?.recycle()
        wallpaperBitmap = loaded
    }

    DisposableEffect(Unit) {
        onDispose {
            previewBitmap?.recycle()
            wallpaperBitmap?.recycle()
        }
    }

    LaunchedEffect(
        wallpaperBitmap,
        stale,
        config.bounds,
        config.blurredHere,
        config.pageScroll,
        config.nudgeX,
        config.nudgeY,
        glass.dark,
    ) {
        val rendered = withContext(Dispatchers.Default) {
            val wp = if (!stale) wallpaperBitmap else null
            val (screenW, screenH) = WidgetPrefs.screenSizePx(ctx)
            val rect = config.bounds ?: Rect(
                (screenW * 0.1f).toInt(),
                (screenH * 0.2f).toInt(),
                (screenW * 0.9f).toInt(),
                (screenH * 0.38f).toInt(),
            )
            val patch = if (wp != null) {
                WidgetPrefs.mapScreenRectToWallpaper(
                    widgetRect = rect,
                    screenW = screenW,
                    screenH = screenH,
                    imgW = wp.width,
                    imgH = wp.height,
                    pageScroll = config.pageScroll,
                    nudgeX = config.nudgeX,
                    nudgeY = config.nudgeY,
                )
            } else null
            LensGlass.render(
                LensGlass.Spec(
                    widthPx = 360,
                    heightPx = 180,
                    cornerRadiusPx = 32f,
                    dark = glass.dark,
                    extraBlur = config.blurredHere,
                ),
                wallpaper = wp,
                patchInWallpaper = patch,
            )
        }
        previewBitmap?.recycle()
        previewBitmap = rendered
    }

    fun updateCfg(change: (WidgetConfig) -> WidgetConfig) {
        config = if (validWidget) WidgetPrefs.update(ctx, widgetId, change) else change(config)
    }

    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .glass(Bar, frosted = true)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Widget glass & options", style = MaterialTheme.typography.headlineSmall)

            previewBitmap?.let { bmp ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Widget glass preview",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(104.dp)
                            .clip(RoundedCornerShape(22.dp)),
                    )
                }
            }

            if (stale) {
                Text(
                    "Your wallpaper changed. Pick the new picture so the glass matches.",
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.danger,
                )
            } else if (!hasWallpaper) {
                Text(
                    "Pick your home screen wallpaper once so the widget can bend its colors like thick glass.",
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.muted,
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !pickBusy,
                    onClick = {
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                ) {
                    Text(
                        when {
                            pickBusy -> "Saving…"
                            stale -> "Pick new wallpaper"
                            hasWallpaper -> "Change wallpaper"
                            else -> "Choose wallpaper"
                        },
                    )
                }
                if (validWidget && config.bounds == null && hasWallpaper) {
                    Text(
                        "Tap anywhere on the widget on your home screen once to lock its spot.",
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.muted,
                    )
                }
            }

            if (hasWallpaper && validWidget) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Wallpaper is blurred here", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Turn on if your launcher blurs this page.",
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.muted,
                        )
                    }
                    Switch(
                        checked = config.blurredHere,
                        onCheckedChange = { v -> updateCfg { it.copy(blurredHere = v) } },
                        modifier = Modifier.semantics { contentDescription = "Wallpaper is blurred here" },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Home screen page", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = config.pageScroll,
                        onValueChange = { v -> updateCfg { it.copy(pageScroll = v) } },
                        valueRange = 0f..1f,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Nudge position", style = MaterialTheme.typography.bodyMedium)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val step = 12
                        RoundButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Nudge left") {
                            updateCfg { it.copy(nudgeX = it.nudgeX - step) }
                        }
                        RoundButton(Icons.Outlined.KeyboardArrowUp, "Nudge up") {
                            updateCfg { it.copy(nudgeY = it.nudgeY - step) }
                        }
                        RoundButton(Icons.Outlined.KeyboardArrowDown, "Nudge down") {
                            updateCfg { it.copy(nudgeY = it.nudgeY + step) }
                        }
                        RoundButton(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Nudge right") {
                            updateCfg { it.copy(nudgeX = it.nudgeX + step) }
                        }
                        OutlinedButton(onClick = {
                            updateCfg { it.copy(nudgeX = 0, nudgeY = 0, pageScroll = 0.5f) }
                        }) { Text("Reset") }
                    }
                }
            }

            if (validWidget) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Show notes from", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Choice("All notes", config.folderId == null) {
                            updateCfg { it.copy(folderId = null) }
                        }
                        folders.forEach { folder ->
                            Choice(folder.name, config.folderId == folder.id) {
                                updateCfg { it.copy(folderId = folder.id) }
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Hide note text", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Show titles only on your home screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.muted,
                        )
                    }
                    Switch(
                        checked = config.hideNoteText,
                        onCheckedChange = { v -> updateCfg { it.copy(hideNoteText = v) } },
                        modifier = Modifier.semantics { contentDescription = "Hide note text" },
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text("Close") }
                Button(onClick = onDone) { Text("Done") }
            }
        }
    }
}
