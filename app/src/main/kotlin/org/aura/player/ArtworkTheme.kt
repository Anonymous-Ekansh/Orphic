package org.aura.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.aura.core.BROWSER_USER_AGENT
import kotlin.math.abs

/**
 * Lightweight artwork color sampler backed by the app's existing OkHttp client.
 * Returns a single vibrant ARGB accent color derived from a small downscaled bitmap.
 * Cached in-memory by URL (max 32 entries) with zero external palette dependencies.
 */
class ArtworkTheme(private val client: OkHttpClient) {
    private val cache = object : LruCache<String, Int>(32) {}

    suspend fun accentFor(url: String?): Int? {
        if (url.isNullOrBlank() || (!url.startsWith("https://") && !url.startsWith("http://"))) return null
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", BROWSER_USER_AGENT)
                    .build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val bytes = res.body?.bytes() ?: return@use null
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 64 && bounds.outHeight / sample > 64) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@use null
                    val scaled = Bitmap.createScaledBitmap(raw, 16, 16, true)
                    val color = extractDominantAccent(scaled)
                    if (scaled !== raw) scaled.recycle()
                    raw.recycle()
                    if (color != null) cache.put(url, color)
                    color
                }
            }.getOrNull()
        }
    }

    private fun extractDominantAccent(bitmap: Bitmap): Int? {
        val bins = FloatArray(12)
        val rSum = FloatArray(12)
        val gSum = FloatArray(12)
        val bSum = FloatArray(12)
        val hsv = FloatArray(3)
        var bestWeight = 0f
        var bestFallback = 0
        var fallbackScore = 0f

        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val a = Color.alpha(pixel)
                if (a < 180) continue
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                Color.RGBToHSV(r, g, b, hsv)
                val s = hsv[1]
                val v = hsv[2]
                // Skip near-black, near-white and very desaturated pixels for primary hue bins.
                val centerBias = 1f - 0.35f * (abs(x - 7.5f) / 7.5f + abs(y - 7.5f) / 7.5f) / 2f
                val neutralWeight = (s * 0.4f + v * 0.6f) * centerBias
                if (v in 0.18f..0.95f && neutralWeight > fallbackScore) {
                    fallbackScore = neutralWeight
                    bestFallback = pixel
                }
                if (v < 0.16f || v > 0.96f || s < 0.18f) continue
                val weight = (s * s * 1.4f + 0.2f) * (1f - abs(v - 0.58f) * 0.7f) * centerBias
                val bin = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
                bins[bin] += weight
                rSum[bin] += r * weight
                gSum[bin] += g * weight
                bSum[bin] += b * weight
                if (bins[bin] > bestWeight) bestWeight = bins[bin]
            }
        }
        if (bestWeight <= 0f) {
            return if (fallbackScore > 0f) bestFallback else null
        }
        val winner = bins.indices.maxByOrNull { bins[it] } ?: return null
        val w = bins[winner].coerceAtLeast(0.001f)
        val out = Color.rgb(
            (rSum[winner] / w).toInt().coerceIn(0, 255),
            (gSum[winner] / w).toInt().coerceIn(0, 255),
            (bSum[winner] / w).toInt().coerceIn(0, 255),
        )
        return out
    }
}
