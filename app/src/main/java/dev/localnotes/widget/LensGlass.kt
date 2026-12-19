package dev.localnotes.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.WindowManager
import androidx.core.graphics.createBitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Renders an etched-glass widget background bitmap using the same rounded-rect SDF,
 * refraction gradient, and directional bevel highlight/shade math as the in-app Glass shader.
 */
object LensGlass {

    data class Spec(
        val widthPx: Int,
        val heightPx: Int,
        val cornerRadiusPx: Float,
        val dark: Boolean,
        val extraBlur: Boolean,
    )

    fun calculateWidgetMemoryCapBytes(context: Context): Long {
        val bounds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
        } else null
        return if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            6L * bounds.width().toLong() * bounds.height().toLong()
        } else {
            val dm = context.resources.displayMetrics
            6L * dm.widthPixels.toLong() * dm.heightPixels.toLong()
        }
    }

    /**
     * Picks a crisp bitmap size within RemoteViews memory limits (at most ~1.2 MB per bitmap
     * and well below a quarter of the device's RemoteViews bitmap cap).
     */
    fun targetBitmapSize(context: Context, widthDp: Int, heightDp: Int, maxDimPx: Int = 560): Pair<Int, Int> {
        val wDp = widthDp.coerceAtLeast(120)
        val hDp = heightDp.coerceAtLeast(100)
        val rawW = (wDp * 1.5f).toInt()
        val rawH = (hDp * 1.5f).toInt()
        val capBytes = (calculateWidgetMemoryCapBytes(context) / 6L).coerceAtMost(1_400_000L)
        val maxPixels = (capBytes / 4L).coerceAtLeast(40_000L)
        var scale = min(1f, maxDimPx.toFloat() / max(rawW, rawH).toFloat())
        val estPixels = rawW * scale * rawH * scale
        if (estPixels > maxPixels) {
            scale *= sqrt(maxPixels.toFloat() / estPixels)
        }
        val w = (rawW * scale).toInt().coerceAtLeast(120)
        val h = (rawH * scale).toInt().coerceAtLeast(100)
        return w to h
    }

    /**
     * Renders the widget background. If [wallpaper] and [patchInWallpaper] are provided,
     * crops the wallpaper patch, blurs it, refracts the rim, and adds directional glass bevel lighting.
     * Otherwise renders a clear etched-glass fallback without a hard white border.
     */
    fun render(
        spec: Spec,
        wallpaper: Bitmap? = null,
        patchInWallpaper: Rect? = null,
    ): Bitmap {
        val w = spec.widthPx.coerceAtLeast(32)
        val h = spec.heightPx.coerceAtLeast(32)
        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)

        val sharpPixels = IntArray(w * h)
        val frostedPixels = IntArray(w * h)
        val hasBg = wallpaper != null && patchInWallpaper != null &&
            patchInWallpaper.width() > 4 && patchInWallpaper.height() > 4

        if (wallpaper != null && patchInWallpaper != null && hasBg) {
            val crop = createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(crop)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            c.drawBitmap(wallpaper, patchInWallpaper, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
            crop.getPixels(sharpPixels, 0, w, 0, 0, w, h)
            crop.recycle()

            System.arraycopy(sharpPixels, 0, frostedPixels, 0, sharpPixels.size)
            val blurRadius = if (spec.extraBlur) (min(w, h) / 7).coerceIn(14, 34) else (min(w, h) / 10).coerceIn(10, 26)
            stackBlur(frostedPixels, w, h, blurRadius)
            if (spec.extraBlur) {
                // Soften sharp rim sample slightly too when Smart Launcher blurs that page.
                stackBlur(sharpPixels, w, h, (min(w, h) / 18).coerceIn(5, 14))
            }
        }

        val hw = w * 0.5f
        val hh = h * 0.5f
        val radius = spec.cornerRadiusPx.coerceIn(4f, min(hw, hh) - 1f)
        val gradRadius = min(radius * 1.5f, min(hw, hh))
        val refractionHeight = min(min(hw, hh) * 0.42f, radius * 1.15f).coerceAtLeast(10f)
        val refractionAmount = (refractionHeight * 1.35f).coerceAtLeast(14f)
        val bevelWidth = (refractionHeight * 0.45f).coerceIn(4f, 14f)
        val depthEffect = 0.35f

        // Top-left light direction (-135 deg) matching AmbientHighlightShaderString.
        val lightX = -0.70710677f
        val lightY = -0.70710677f

        // Center tint keeps widget labels legible on both bright and dark wallpapers.
        val tintR: Int
        val tintG: Int
        val tintB: Int
        val tintA: Float
        if (!hasBg) {
            if (spec.dark) {
                tintR = 16; tintG = 22; tintB = 40; tintA = 0.56f
            } else {
                tintR = 244; tintG = 247; tintB = 255; tintA = 0.64f
            }
        } else if (spec.dark) {
            tintR = 12; tintG = 16; tintB = 30; tintA = 0.54f
        } else {
            tintR = 248; tintG = 250; tintB = 255; tintA = 0.58f
        }

        val outPixels = IntArray(w * h)
        val innerMinX = hw - radius - refractionHeight
        val innerMinY = hh - radius - refractionHeight

        for (y in 0 until h) {
            val cy = (y + 0.5f) - hh
            val absCy = abs(cy)
            val rowOff = y * w
            for (x in 0 until w) {
                val cx = (x + 0.5f) - hw
                val absCx = abs(cx)

                // Fast path: deep inside flat frosted center, no SDF or refraction needed.
                if (absCx < innerMinX && absCy < innerMinY) {
                    outPixels[rowOff + x] = applyCenterTint(
                        hasBg, frostedPixels[rowOff + x], tintR, tintG, tintB, tintA, 1f
                    )
                    continue
                }

                val sd = sdRoundedRect(absCx, absCy, hw, hh, radius)
                if (sd >= 0.5f) {
                    outPixels[rowOff + x] = 0
                    continue
                }

                val edgeAlpha = (0.5f - sd).coerceIn(0f, 1f)
                val insideDist = (-sd).coerceAtLeast(0f)

                if (insideDist >= refractionHeight) {
                    outPixels[rowOff + x] = applyCenterTint(
                        hasBg, frostedPixels[rowOff + x], tintR, tintG, tintB, tintA, edgeAlpha
                    )
                    continue
                }

                // Gradient of rounded rect SDF + radial depth vector for stronger corner refraction.
                var gx = 0f
                var gy = 0f
                val cornerX = absCx - (hw - gradRadius)
                val cornerY = absCy - (hh - gradRadius)
                if (cornerX >= 0f || cornerY >= 0f) {
                    val mx = max(cornerX, 0f)
                    val my = max(cornerY, 0f)
                    val len = sqrt(mx * mx + my * my).coerceAtLeast(1e-5f)
                    gx = (if (cx >= 0f) 1f else -1f) * (mx / len)
                    gy = (if (cy >= 0f) 1f else -1f) * (my / len)
                } else {
                    if (cornerX >= cornerY) {
                        gx = if (cx >= 0f) 1f else -1f
                    } else {
                        gy = if (cy >= 0f) 1f else -1f
                    }
                }

                val centerLen = sqrt(cx * cx + cy * cy).coerceAtLeast(1e-5f)
                val dx = gx + depthEffect * (cx / centerLen)
                val dy = gy + depthEffect * (cy / centerLen)
                val dLen = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-5f)
                val nx = dx / dLen
                val ny = dy / dLen

                // Base sample: frosted interior blending to refracted background toward the rim.
                var r: Float
                var g: Float
                var b: Float
                var baseAlpha = 1f
                if (hasBg) {
                    val normRim = (1f - insideDist / refractionHeight).coerceIn(0f, 1f)
                    val disp = circleMap(normRim) * refractionAmount
                    val sx = (x + nx * disp).coerceIn(0f, (w - 1).toFloat())
                    val sy = (y + ny * disp).coerceIn(0f, (h - 1).toFloat())
                    val refracted = sampleBilinear(sharpPixels, w, h, sx, sy)
                    val frosted = frostedPixels[rowOff + x]

                    // Outer 65% of the rim bends the clearer background; inner part merges into frost.
                    val rimMix = (normRim * normRim * 0.85f).coerceIn(0f, 0.88f)
                    val frR = ((frosted ushr 16) and 0xFF).toFloat()
                    val frG = ((frosted ushr 8) and 0xFF).toFloat()
                    val frB = (frosted and 0xFF).toFloat()
                    val rfR = ((refracted ushr 16) and 0xFF).toFloat()
                    val rfG = ((refracted ushr 8) and 0xFF).toFloat()
                    val rfB = (refracted and 0xFF).toFloat()

                    val mR = frR + (rfR - frR) * rimMix
                    val mG = frG + (rfG - frG) * rimMix
                    val mB = frB + (rfB - frB) * rimMix

                    // Slightly lighter frost tint at the refracting rim so bent colors show through.
                    val localTint = tintA * (1f - rimMix * 0.55f)
                    r = mR + (tintR - mR) * localTint
                    g = mG + (tintG - mG) * localTint
                    b = mB + (tintB - mB) * localTint
                } else {
                    r = tintR.toFloat()
                    g = tintG.toFloat()
                    b = tintB.toFloat()
                    baseAlpha = tintA
                }

                // Directional glass rim highlight (light side) and subtle shade (opposite side).
                // Zero uniform outline: perpendicular sides fade to 0.
                if (insideDist < bevelWidth) {
                    val bevelFalloff = ((bevelWidth - insideDist) / bevelWidth).pow(1.6f)
                    val lightDot = nx * lightX + ny * lightY
                    if (lightDot > 0f) {
                        val intensity = lightDot.pow(1.5f) * bevelFalloff * (if (spec.dark) 0.42f else 0.58f)
                        if (hasBg) {
                            r += (255f - r) * intensity
                            g += (255f - g) * intensity
                            b += (255f - b) * intensity
                        } else {
                            // Boost both color and alpha slightly on the lit bevel for clear glass.
                            r += (255f - r) * intensity
                            g += (255f - g) * intensity
                            b += (255f - b) * intensity
                            baseAlpha = (baseAlpha + intensity * 0.35f).coerceAtMost(0.95f)
                        }
                    } else if (lightDot < 0f) {
                        val shade = (-lightDot).pow(1.5f) * bevelFalloff * (if (spec.dark) 0.36f else 0.16f)
                        if (hasBg) {
                            r *= (1f - shade)
                            g *= (1f - shade)
                            b *= (1f - shade)
                        } else {
                            r *= (1f - shade * 0.7f)
                            g *= (1f - shade * 0.7f)
                            b *= (1f - shade * 0.7f)
                            baseAlpha = (baseAlpha + shade * 0.12f).coerceAtMost(0.85f)
                        }
                    }
                }

                val finalA = (baseAlpha * edgeAlpha * 255f + 0.5f).toInt().coerceIn(0, 255)
                val finalR = (r + 0.5f).toInt().coerceIn(0, 255)
                val finalG = (g + 0.5f).toInt().coerceIn(0, 255)
                val finalB = (b + 0.5f).toInt().coerceIn(0, 255)
                outPixels[rowOff + x] = (finalA shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
            }
        }

        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun applyCenterTint(
        hasBg: Boolean,
        frosted: Int,
        tintR: Int,
        tintG: Int,
        tintB: Int,
        tintA: Float,
        edgeAlpha: Float,
    ): Int {
        if (!hasBg) {
            val a = (tintA * edgeAlpha * 255f + 0.5f).toInt().coerceIn(0, 255)
            return (a shl 24) or (tintR shl 16) or (tintG shl 8) or tintB
        }
        val frR = (frosted ushr 16) and 0xFF
        val frG = (frosted ushr 8) and 0xFF
        val frB = frosted and 0xFF
        val r = (frR + (tintR - frR) * tintA + 0.5f).toInt().coerceIn(0, 255)
        val g = (frG + (tintG - frG) * tintA + 0.5f).toInt().coerceIn(0, 255)
        val b = (frB + (tintB - frB) * tintA + 0.5f).toInt().coerceIn(0, 255)
        val a = (edgeAlpha * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sdRoundedRect(absX: Float, absY: Float, halfW: Float, halfH: Float, radius: Float): Float {
        val cx = absX - (halfW - radius)
        val cy = absY - (halfH - radius)
        val ox = max(cx, 0f)
        val oy = max(cy, 0f)
        val outside = sqrt(ox * ox + oy * oy) - radius
        val inside = min(max(cx, cy), 0f)
        return outside + inside
    }

    private fun circleMap(x: Float): Float = 1f - sqrt((1f - x * x).coerceAtLeast(0f))

    private fun sampleBilinear(pixels: IntArray, w: Int, h: Int, fx: Float, fy: Float): Int {
        val x0 = fx.toInt().coerceIn(0, w - 1)
        val y0 = fy.toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val tx = fx - x0
        val ty = fy - y0
        val p00 = pixels[y0 * w + x0]
        val p10 = pixels[y0 * w + x1]
        val p01 = pixels[y1 * w + x0]
        val p11 = pixels[y1 * w + x1]

        fun ch(shift: Int): Int {
            val c00 = (p00 ushr shift) and 0xFF
            val c10 = (p10 ushr shift) and 0xFF
            val c01 = (p01 ushr shift) and 0xFF
            val c11 = (p11 ushr shift) and 0xFF
            val top = c00 + (c10 - c00) * tx
            val bot = c01 + (c11 - c01) * tx
            return (top + (bot - top) * ty + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Fast O(W*H) separable box/stack blur in place (3 passes approximates Gaussian). */
    private fun stackBlur(pixels: IntArray, w: Int, h: Int, radius: Int) {
        if (radius < 1) return
        val temp = IntArray(w * h)
        repeat(2) {
            boxBlurH(pixels, temp, w, h, radius)
            boxBlurV(temp, pixels, w, h, radius)
        }
    }

    private fun boxBlurH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = src[row + k.coerceIn(0, w - 1)]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = src[row + (x + r + 1).coerceAtMost(w - 1)]
                val sub = src[row + (x - r).coerceAtLeast(0)]
                sr += ((add ushr 16) and 0xFF) - ((sub ushr 16) and 0xFF)
                sg += ((add ushr 8) and 0xFF) - ((sub ushr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
            }
        }
    }

    private fun boxBlurV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = r * 2 + 1
        for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = src[k.coerceIn(0, h - 1) * w + x]
                sr += (p ushr 16) and 0xFF
                sg += (p ushr 8) and 0xFF
                sb += p and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] = (0xFF shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = src[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val sub = src[(y - r).coerceAtLeast(0) * w + x]
                sr += ((add ushr 16) and 0xFF) - ((sub ushr 16) and 0xFF)
                sg += ((add ushr 8) and 0xFF) - ((sub ushr 8) and 0xFF)
                sb += (add and 0xFF) - (sub and 0xFF)
            }
        }
    }
}
