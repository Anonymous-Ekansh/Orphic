package org.aura.player

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.aura.core.BROWSER_USER_AGENT
import org.aura.core.Track
import java.io.File
import java.io.FileOutputStream

/**
 * Renders an Orphic-branded 1080×1350 PNG lyric quote poster and shares it via FileProvider.
 */
object LyricCardExporter {
    private const val WIDTH = 1080
    private const val HEIGHT = 1350
    private val LIME = Color.parseColor("#B6FF3B")
    private val BG_DARK = Color.parseColor("#0B0C0E")
    private val CARD_DARK = Color.parseColor("#16181F")
    private val INK = Color.parseColor("#EAF6FF")
    private val SUB = Color.parseColor("#A7A3C2")

    suspend fun share(
        context: Context,
        client: OkHttpClient,
        track: Track,
        lyricLine: String,
        accentArgb: Int?,
        artworkLoader: ArtworkLoader? = null,
    ) {
        val file = withContext(Dispatchers.IO) {
            val loaded = artworkLoader?.loadBlocking(track.artwork, 512)
            val owned = loaded == null
            val art = loaded ?: fetchArtwork(client, track.artwork)?.let { ArtworkLoader.trimLetterbox(it) }
            val bitmap = renderCard(context, track, lyricLine.trim(), art, accentArgb)
            val dir = File(context.cacheDir, "shared_cards").apply { mkdirs() }
            // A later share must not overwrite a card that a receiver is still opening.
            val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            dir.listFiles()?.filter { it.name.startsWith("orphic-lyric") && it.lastModified() < cutoff }
                ?.forEach { it.delete() }
            val out = File.createTempFile("orphic-lyric-", ".png", dir)
            FileOutputStream(out).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 95, stream))
            }
            bitmap.recycle()
            if (owned) art?.recycle()
            out
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "“${lyricLine.trim()}”\n— ${track.title} · ${track.artist.name} (Orphic)")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        withContext(Dispatchers.Main) {
            runCatching {
                context.startActivity(Intent.createChooser(intent, "Share lyric card"))
            }
        }
    }

    private fun fetchArtwork(client: OkHttpClient, url: String?): Bitmap? {
        if (url.isNullOrBlank() || (!url.startsWith("https://") && !url.startsWith("http://"))) return null
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_USER_AGENT)
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val bytes = res.body?.bytes() ?: return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()
    }

    private fun renderCard(
        context: Context,
        track: Track,
        quote: String,
        artwork: Bitmap?,
        accentArgb: Int?,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val baseAccent = accentArgb ?: LIME
        val hsv = FloatArray(3)
        Color.colorToHSV(baseAccent, hsv)
        val ambientTop = Color.HSVToColor(255, floatArrayOf(hsv[0], (hsv[1] * 0.72f).coerceIn(0.2f, 0.78f), 0.24f))
        val ambientGlow = Color.HSVToColor(110, floatArrayOf(hsv[0], (hsv[1] * 0.85f).coerceIn(0.28f, 0.88f), 0.62f))
        val brightAccent = Color.HSVToColor(255, floatArrayOf(hsv[0], (hsv[1] * 0.65f).coerceIn(0.25f, 0.75f), 0.94f))

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, HEIGHT.toFloat(),
                intArrayOf(ambientTop, BG_DARK, BG_DARK),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)

        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                WIDTH * 0.5f, HEIGHT * 0.28f, WIDTH * 0.72f,
                intArrayOf(ambientGlow, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), glowPaint)

        val panelRect = RectF(64f, 84f, WIDTH - 64f, HEIGHT - 84f)
        val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(178, 18, 20, 26) }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(46, 234, 246, 255)
        }
        canvas.drawRoundRect(panelRect, 48f, 48f, panelPaint)
        canvas.drawRoundRect(panelRect, 48f, 48f, strokePaint)

        val pixelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LIME }
        val px = 14f
        canvas.drawRect(WIDTH - 124f, 134f, WIDTH - 124f + px, 134f + px, pixelPaint)
        canvas.drawRect(WIDTH - 124f - px - 6f, 134f, WIDTH - 124f - 6f, 134f + px, Paint().apply {
            color = Color.argb(95, 182, 255, 59)
        })
        canvas.drawRect(WIDTH - 124f, 134f + px + 6f, WIDTH - 124f + px, 134f + px * 2 + 6f, Paint().apply {
            color = Color.argb(95, 182, 255, 59)
        })

        val brandFont = loadFont(context, "composeResources/org.aura.resources/font/pixelifysans.ttf") ?: Typeface.DEFAULT_BOLD
        val bodyFont = loadFont(context, "composeResources/org.aura.resources/font/outfit.ttf") ?: Typeface.DEFAULT
        val bodySemi = loadFont(context, "composeResources/org.aura.resources/font/outfit_semibold.ttf") ?: bodyFont

        val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = LIME
            textSize = 42f
            typeface = Typeface.create(brandFont, Typeface.BOLD)
        }
        canvas.drawText("orphic.", 122f, 168f, brandPaint)

        val artSize = 118f
        val artRect = RectF(122f, 230f, 122f + artSize, 230f + artSize)
        if (artwork != null) {
            val clipPath = Path().apply { addRoundRect(artRect, 22f, 22f, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clipPath)
            val srcSize = minOf(artwork.width, artwork.height)
            val sx = (artwork.width - srcSize) / 2
            val sy = (artwork.height - srcSize) / 2
            val src = android.graphics.Rect(sx, sy, sx + srcSize, sy + srcSize)
            canvas.drawBitmap(artwork, src, artRect, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            canvas.restore()
        } else {
            val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CARD_DARK }
            canvas.drawRoundRect(artRect, 22f, 22f, fallbackPaint)
        }
        canvas.drawRoundRect(artRect, 22f, 22f, strokePaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            textSize = 36f
            typeface = Typeface.create(bodySemi, Typeface.NORMAL)
        }
        val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SUB
            textSize = 28f
            typeface = Typeface.create(bodyFont, Typeface.NORMAL)
        }
        val maxMetaWidth = (WIDTH - 122 - 122 - artSize - 32).toInt()
        val safeTitle = ellipsize(track.title, titlePaint, maxMetaWidth)
        val safeArtist = ellipsize(track.artist.name, artistPaint, maxMetaWidth)
        canvas.drawText(safeTitle, 122f + artSize + 30f, 282f, titlePaint)
        canvas.drawText(safeArtist, 122f + artSize + 30f, 326f, artistPaint)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, Color.red(brightAccent), Color.green(brightAccent), Color.blue(brightAccent))
            strokeWidth = 3f
        }
        canvas.drawLine(122f, 412f, 240f, 412f, linePaint)

        val quoteSize = when {
            quote.length <= 42 -> 74f
            quote.length <= 84 -> 62f
            quote.length <= 130 -> 52f
            else -> 44f
        }
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            textSize = quoteSize
            typeface = Typeface.create(bodySemi, Typeface.NORMAL)
        }
        val quoteWidth = WIDTH - 244
        val displayQuote = if (quote.startsWith("“")) quote else "“$quote”"
        val availableHeight = 680f
        fun measure() = StaticLayout.Builder.obtain(displayQuote, 0, displayQuote.length, quotePaint, quoteWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(quotePaint.textSize * 0.18f, 1f)
            .build()
        // Measure wrapped text in the actual export font. Source lines can wrap onto multiple rows.
        var layout = measure()
        while (layout.height > availableHeight && quotePaint.textSize > 26f) {
            quotePaint.textSize = maxOf(26f, quotePaint.textSize - 3f)
            layout = measure()
        }
        val scale = minOf(1f, availableHeight / layout.height.coerceAtLeast(1))
        val topY = 472f + (availableHeight - layout.height * scale) * 0.42f
        canvas.save()
        canvas.translate(122f, topY)
        canvas.scale(scale, scale)
        layout.draw(canvas)
        canvas.restore()

        val footPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 167, 163, 194)
            textSize = 24f
            typeface = Typeface.create(bodyFont, Typeface.NORMAL)
        }
        val footerLabel = track.album?.title?.takeIf { it.isNotBlank() } ?: "Orphic"
        canvas.drawText(ellipsize(footerLabel, footPaint, quoteWidth - 180), 122f, HEIGHT - 134f, footPaint)

        val tagPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = brightAccent
            textSize = 24f
            typeface = Typeface.create(bodyFont, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText("LYRICS CARD", WIDTH - 122f, HEIGHT - 134f, tagPaint)

        return bmp
    }

    private fun loadFont(context: Context, assetPath: String): Typeface? = runCatching {
        Typeface.createFromAsset(context.assets, assetPath)
    }.getOrNull()

    private fun ellipsize(text: String, paint: TextPaint, maxWidth: Int): String {
        if (paint.measureText(text) <= maxWidth) return text
        var out = text
        while (out.length > 1 && paint.measureText("$out…") > maxWidth) {
            out = out.dropLast(1)
        }
        return "$out…"
    }
}
