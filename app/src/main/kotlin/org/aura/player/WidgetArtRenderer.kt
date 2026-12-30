package org.aura.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.max

/**
 * Offscreen renderer for Orphic's frosted album-art home-screen widgets.
 * Produces compact, rounded bitmaps compatible with Android's RemoteViews binder limits (API 26+).
 */
object WidgetArtRenderer {
    private val LIME = Color.parseColor("#B6FF3B")
    private val BASE_DARK = Color.parseColor("#0B0D12")
    private val FALLBACK_CARD = Color.parseColor("#181B24")

    fun extractAccent(bitmap: Bitmap?): Int {
        if (bitmap == null) return LIME
        val tiny = Bitmap.createScaledBitmap(bitmap, 12, 12, true)
        val hsv = FloatArray(3)
        val bins = FloatArray(12)
        val rSum = FloatArray(12)
        val gSum = FloatArray(12)
        val bSum = FloatArray(12)
        var best = 0f
        for (y in 0 until tiny.height) {
            for (x in 0 until tiny.width) {
                val p = tiny.getPixel(x, y)
                if (Color.alpha(p) < 180) continue
                val r = Color.red(p)
                val g = Color.green(p)
                val b = Color.blue(p)
                Color.RGBToHSV(r, g, b, hsv)
                if (hsv[2] < 0.16f || hsv[2] > 0.96f || hsv[1] < 0.18f) continue
                val weight = (hsv[1] * hsv[1] * 1.4f + 0.2f) * (1f - abs(hsv[2] - 0.58f) * 0.65f)
                val bin = (hsv[0] / 30f).toInt().coerceIn(0, 11)
                bins[bin] += weight
                rSum[bin] += r * weight
                gSum[bin] += g * weight
                bSum[bin] += b * weight
                if (bins[bin] > best) best = bins[bin]
            }
        }
        if (tiny !== bitmap) tiny.recycle()
        if (best <= 0f) return LIME
        val winner = bins.indices.maxByOrNull { bins[it] } ?: return LIME
        val w = bins[winner].coerceAtLeast(0.001f)
        return Color.rgb(
            (rSum[winner] / w).toInt().coerceIn(0, 255),
            (gSum[winner] / w).toInt().coerceIn(0, 255),
            (bSum[winner] / w).toInt().coerceIn(0, 255),
        )
    }

    /** Creates a readable light accent derived from the artwork hue (used for badges/progress). */
    fun readableAccent(rawAccent: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(rawAccent, hsv)
        hsv[1] = hsv[1].coerceIn(0.32f, 0.85f)
        hsv[2] = hsv[2].coerceAtLeast(0.88f)
        return Color.HSVToColor(255, hsv)
    }

    /**
     * Renders a full-bleed rounded glass backdrop with blurred album art, ambient glow,
     * subtle dark scrim for guaranteed text legibility, specular rim, and pixel corner mark.
     */
    fun renderBackdrop(
        width: Int,
        height: Int,
        cornerRadius: Float,
        artwork: Bitmap?,
        accentArgb: Int,
        playing: Boolean,
        hero: Boolean,
    ): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val clipPath = Path().apply { addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        // Base deep obsidian fill
        val hsv = FloatArray(3)
        Color.colorToHSV(accentArgb, hsv)
        val tintDark = Color.HSVToColor(255, floatArrayOf(hsv[0], (hsv[1] * 0.65f).coerceIn(0.18f, 0.72f), 0.16f))
        val tintGlow = Color.HSVToColor(if (hero) 150 else 135, floatArrayOf(hsv[0], (hsv[1] * 0.82f).coerceIn(0.28f, 0.90f), 0.52f))

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(tintDark, BASE_DARK),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, basePaint)

        // Soft blurred artwork bleed
        if (artwork != null) {
            val blurred = fastBlur(artwork, if (hero) 64 else 56, radius = if (hero) 6 else 5)
            val dest = centerCropDest(blurred.width, blurred.height, width, height)
            val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = if (hero) 165 else 150
            }
            canvas.drawBitmap(blurred, null, dest, artPaint)
            blurred.recycle()
        }

        // Ambient radial color bloom anchored behind the artwork slot
        val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * (if (hero) 0.22f else 0.14f),
                height * (if (hero) 0.42f else 0.5f),
                max(width, height) * (if (hero) 0.72f else 0.62f),
                intArrayOf(tintGlow, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, bloomPaint)

        // Crisp legibility scrim (left-to-right on bar, top-to-bottom + left-to-right on hero)
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = if (hero) {
                LinearGradient(
                    0f, 0f, 0f, height.toFloat(),
                    intArrayOf(Color.argb(65, 8, 10, 14), Color.argb(145, 8, 10, 14), Color.argb(215, 7, 9, 13)),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            } else {
                LinearGradient(
                    0f, 0f, width.toFloat(), 0f,
                    intArrayOf(Color.argb(85, 8, 10, 14), Color.argb(165, 8, 10, 14), Color.argb(195, 7, 9, 13)),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
        }
        canvas.drawRect(rect, scrimPaint)

        // Signature top specular sheen (subtle glass edge)
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, height * 0.28f,
                intArrayOf(Color.argb(38, 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.28f, sheenPaint)

        // Tiny Orphic pixel corner accent (glows brighter while playing)
        val dot = if (hero) 6f else 5f
        val pad = if (hero) 22f else 14f
        val right = width - pad
        val top = pad
        val accentDot = Paint().apply { color = if (playing) LIME else Color.argb(130, 182, 255, 59) }
        val dimDot = Paint().apply { color = Color.argb(if (playing) 115 else 55, 182, 255, 59) }
        canvas.drawRect(right - dot, top, right, top + dot, accentDot)
        canvas.drawRect(right - dot * 2 - 4f, top, right - dot - 4f, top + dot, dimDot)
        canvas.drawRect(right - dot, top + dot + 4f, right, top + dot * 2 + 4f, dimDot)

        // Hairline border inside clip
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = if (hero) 2.5f else 2f
            color = Color.argb(54, 234, 246, 255)
        }
        canvas.drawRoundRect(
            RectF(1f, 1f, width - 1f, height - 1f),
            cornerRadius,
            cornerRadius,
            strokePaint,
        )

        canvas.restore()
        return out
    }

    /** Renders a crisp square album cover with smooth rounded corners and a faint glass rim. */
    fun renderRoundedCover(sizePx: Int, cornerRadius: Float, artwork: Bitmap?): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        val path = Path().apply { addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(path)
        if (artwork != null) {
            val side = minOf(artwork.width, artwork.height)
            val sx = (artwork.width - side) / 2
            val sy = (artwork.height - side) / 2
            val src = Rect(sx, sy, sx + side, sy + side)
            canvas.drawBitmap(artwork, src, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        } else {
            canvas.drawColor(FALLBACK_CARD)
            val dotPaint = Paint().apply { color = LIME }
            val unit = sizePx / 6f
            canvas.drawRect(unit * 2.2f, unit * 2.2f, unit * 3.8f, unit * 3.8f, dotPaint)
        }
        canvas.restore()

        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(66, 255, 255, 255)
        }
        canvas.drawRoundRect(RectF(1f, 1f, sizePx - 1f, sizePx - 1f), cornerRadius, cornerRadius, rim)
        return out
    }

    /** Renders `orphic.` using the app's actual bundled Pixelify Sans font. */
    fun renderBrandBadge(context: Context, accentArgb: Int, playing: Boolean): Bitmap {
        val w = 160
        val h = 36
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val font = runCatching {
            Typeface.createFromAsset(context.assets, "composeResources/org.aura.resources/font/pixelifysans.ttf")
        }.getOrNull() ?: Typeface.DEFAULT_BOLD
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (playing) LIME else readableAccent(accentArgb)
            textSize = 26f
            typeface = Typeface.create(font, Typeface.BOLD)
        }
        canvas.drawText("orphic.", 2f, 27f, paint)
        return bmp
    }

    /** Renders a sharp circular play/pause button matching the track's accent glow. */
    fun renderPlayButton(sizePx: Int, playing: Boolean, accentArgb: Int): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val r = sizePx * 0.44f

        val circleColor = readableAccent(accentArgb)
        // Soft ambient halo around button matching the progress ribbon accent
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, sizePx * 0.52f,
                intArrayOf(
                    Color.argb(if (playing) 105 else 65, Color.red(circleColor), Color.green(circleColor), Color.blue(circleColor)),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, sizePx * 0.52f, halo)

        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = circleColor }
        canvas.drawCircle(cx, cy, r, circlePaint)

        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0C0E") }
        if (playing) {
            val bw = r * 0.28f
            val bh = r * 0.86f
            val gap = r * 0.17f
            canvas.drawRoundRect(RectF(cx - gap - bw, cy - bh / 2f, cx - gap, cy + bh / 2f), 4f, 4f, glyphPaint)
            canvas.drawRoundRect(RectF(cx + gap, cy - bh / 2f, cx + gap + bw, cy + bh / 2f), 4f, 4f, glyphPaint)
        } else {
            val path = Path().apply {
                moveTo(cx - r * 0.25f, cy - r * 0.44f)
                lineTo(cx + r * 0.48f, cy)
                lineTo(cx - r * 0.25f, cy + r * 0.44f)
                close()
            }
            canvas.drawPath(path, glyphPaint)
        }
        return bmp
    }

    /** Renders the silky Twin-Harmonic Ribbon with quadratic midpoint Bézier smoothing & soft glowing diamond. */
    fun renderProgressBar(width: Int, height: Int, fraction: Float, accentArgb: Int, phase: Int = 0, playing: Boolean = false): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val safe = fraction.coerceIn(0f, 1f)
        val pad = height * 0.52f
        val span = (width - pad * 2f).coerceAtLeast(1f)
        val endX = pad + span * safe
        val cy = height / 2f
        val litColor = readableAccent(accentArgb)
        val amp = height * if (playing) 0.30f else 0.06f
        val angle = phase * (Math.PI * 2.0 / 6.0)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(68, 234, 246, 255)
            strokeWidth = (height * 0.14f).coerceAtLeast(2.4f)
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        if (endX < pad + span) {
            canvas.drawLine(endX, cy, pad + span, cy, trackPaint)
        }

        fun smoothWave(length: Float, freq: Double, phaseShift: Double, squared: Boolean): Path {
            val samples = (length / 4f).toInt().coerceIn(8, 160)
            val dx = length / samples
            val path = Path()
            fun env(t: Float): Float {
                val s = kotlin.math.sin(t * Math.PI).toFloat()
                return if (squared) s * s else 0.15f * s + 0.85f * s * s
            }
            var prevX = pad
            var prevY = cy + kotlin.math.sin(phaseShift).toFloat() * amp * env(0f)
            path.moveTo(prevX, prevY)
            for (i in 1..samples) {
                val x = i * dx
                val t = (x / length).coerceIn(0f, 1f)
                val cx = pad + x
                val y = cy + kotlin.math.sin(x * freq + phaseShift).toFloat() * amp * env(t)
                path.quadTo(prevX, prevY, (prevX + cx) * 0.5f, (prevY + y) * 0.5f)
                prevX = cx
                prevY = y
            }
            path.lineTo(pad + length, cy)
            return path
        }

        val playedLen = endX - pad
        if (playedLen > 3f) {
            val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(95, Color.red(litColor), Color.green(litColor), Color.blue(litColor))
                strokeWidth = (height * 0.18f).coerceAtLeast(2.8f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                style = Paint.Style.STROKE
            }
            val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = litColor
                strokeWidth = (height * 0.21f).coerceAtLeast(3.2f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                style = Paint.Style.STROKE
            }
            canvas.drawPath(smoothWave(playedLen, 0.030, angle, squared = true), ghostPaint)
            canvas.drawPath(smoothWave(playedLen, 0.030, -angle * 1.6, squared = false), primaryPaint)
        }

        // Luminous soft-edged rotated diamond playhead
        val r = (height * 0.24f).coerceAtLeast(3.6f)
        val auraR = r * 2.1f
        val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                endX, cy, auraR,
                intArrayOf(Color.argb(110, Color.red(litColor), Color.green(litColor), Color.blue(litColor)), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F4F8FF") }
        canvas.drawCircle(endX, cy, auraR, auraPaint)
        canvas.save()
        canvas.rotate(45f, endX, cy)
        val corner = r * 0.28f
        canvas.drawRoundRect(RectF(endX - r, cy - r, endX + r, cy + r), corner, corner, headPaint)
        canvas.restore()
        return bmp
    }

    /** Applies a fast, smooth 2-pass box blur on a small bitmap (pure Kotlin, zero RenderScript). */
    private fun fastBlur(src: Bitmap, targetMax: Int, radius: Int): Bitmap {
        val scale = targetMax.toFloat() / max(src.width, src.height).coerceAtLeast(1)
        val w = (src.width * scale).toInt().coerceAtLeast(12)
        val h = (src.height * scale).toInt().coerceAtLeast(12)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)

        repeat(2) {
            // Horizontal pass
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    var r = 0; var g = 0; var b = 0; var c = 0
                    for (k in -radius..radius) {
                        val xi = (x + k).coerceIn(0, w - 1)
                        val p = pixels[row + xi]
                        r += Color.red(p); g += Color.green(p); b += Color.blue(p); c++
                    }
                    temp[row + x] = Color.rgb(r / c, g / c, b / c)
                }
            }
            // Vertical pass
            for (y in 0 until h) {
                for (x in 0 until w) {
                    var r = 0; var g = 0; var b = 0; var c = 0
                    for (k in -radius..radius) {
                        val yi = (y + k).coerceIn(0, h - 1)
                        val p = temp[yi * w + x]
                        r += Color.red(p); g += Color.green(p); b += Color.blue(p); c++
                    }
                    pixels[y * w + x] = Color.rgb(r / c, g / c, b / c)
                }
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== src) scaled.recycle()
        return out
    }

    private fun centerCropDest(srcW: Int, srcH: Int, dstW: Int, dstH: Int): RectF {
        val scale = max(dstW.toFloat() / srcW, dstH.toFloat() / srcH)
        val w = srcW * scale
        val h = srcH * scale
        val left = (dstW - w) / 2f
        val top = (dstH - h) / 2f
        return RectF(left, top, left + w, top + h)
    }

    fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return if (secs < 10) "$mins:0$secs" else "$mins:$secs"
    }
}
