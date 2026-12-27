package org.aura.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Shared engine behind Orphic's frosted album-art widgets:
 * - 4×1 compact glass bar ([OrphicWidgetProvider])
 * - 4×2 editorial poster card ([OrphicHeroWidgetProvider])
 */
class OrphicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        lastFullBarKey = ""
        updateAll(context, currentSnapshot)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        handleAction(context, intent.action)
    }

    data class Snapshot(
        val title: String = "Orphic",
        val artist: String = "Tap to listen",
        val source: String = "",
        val playing: Boolean = false,
        val elapsedMs: Long = 0L,
        val durationMs: Long = 0L,
        val artworkUrl: String? = null,
    )

    companion object {
        const val ACTION_PREV = "org.aura.player.WIDGET_PREV"
        const val ACTION_TOGGLE = "org.aura.player.WIDGET_TOGGLE"
        const val ACTION_NEXT = "org.aura.player.WIDGET_NEXT"

        private val LIME = Color.parseColor("#B6FF3B")
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile internal var currentSnapshot = Snapshot()
        @Volatile private var cachedUrl: String? = null
        @Volatile private var cachedRawArt: Bitmap? = null
        @Volatile private var cachedAccent: Int = LIME
        @Volatile private var inFlightUrl: String? = null

        @Volatile private var cachedBarBackdrop: Bitmap? = null
        @Volatile private var cachedBarBackdropKey: String = ""
        @Volatile private var cachedHeroBackdrop: Bitmap? = null
        @Volatile private var cachedHeroBackdropKey: String = ""
        @Volatile private var cachedBarCover: Bitmap? = null
        @Volatile private var cachedHeroCover: Bitmap? = null
        @Volatile private var cachedCoverKey: String = ""
        @Volatile private var cachedBrandBadge: Bitmap? = null
        @Volatile private var cachedBrandKey: String = ""
        @Volatile private var cachedBarPlayBtn: Bitmap? = null
        @Volatile private var cachedHeroPlayBtn: Bitmap? = null
        @Volatile private var cachedPlayBtnKey: String = ""
        @Volatile internal var lastFullBarKey: String = ""
        @Volatile internal var lastFullHeroKey: String = ""

        fun hasAnyWidget(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            val barIds = manager.getAppWidgetIds(ComponentName(context, OrphicWidgetProvider::class.java))
            val heroIds = manager.getAppWidgetIds(ComponentName(context, OrphicHeroWidgetProvider::class.java))
            return barIds.isNotEmpty() || heroIds.isNotEmpty()
        }

        internal fun handleAction(context: Context, action: String?) {
            if (action == null) return
            if (action in listOf(ACTION_PREV, ACTION_TOGGLE, ACTION_NEXT)) {
                if (!PlaybackService.dispatchWidgetAction(action)) {
                    val launch = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    runCatching { context.startActivity(launch) }
                }
            }
        }

        fun updateAll(context: Context, snapshot: Snapshot) {
            currentSnapshot = snapshot
            val manager = AppWidgetManager.getInstance(context)
            val barIds = manager.getAppWidgetIds(ComponentName(context, OrphicWidgetProvider::class.java))
            val heroIds = manager.getAppWidgetIds(ComponentName(context, OrphicHeroWidgetProvider::class.java))
            if (barIds.isEmpty() && heroIds.isEmpty()) return

            val url = snapshot.artworkUrl
            val app = context.applicationContext as? AuraApp
            var activeArt: Bitmap? = null
            var activeAccent = LIME

            if (!url.isNullOrBlank()) {
                if (url == cachedUrl && cachedRawArt != null && cachedRawArt?.isRecycled == false) {
                    activeArt = cachedRawArt
                    activeAccent = cachedAccent
                } else {
                    val warm = app?.artworkLoader?.getCached(url)
                    if (warm != null) {
                        val accent = WidgetArtRenderer.extractAccent(warm)
                        cachedUrl = url
                        cachedRawArt = warm
                        cachedAccent = accent
                        cachedBarBackdropKey = ""
                        cachedHeroBackdropKey = ""
                        cachedCoverKey = ""
                        cachedBrandKey = ""
                        cachedPlayBtnKey = ""
                        lastFullBarKey = ""
                        lastFullHeroKey = ""
                        activeArt = warm
                        activeAccent = accent
                    }
                }
            }

            pushAll(context, manager, barIds, heroIds, snapshot, activeArt, activeAccent)

            if (!url.isNullOrBlank() && activeArt == null && inFlightUrl != url && app != null) {
                inFlightUrl = url
                scope.launch {
                    try {
                        // Uses shared ArtworkLoader: handles https/http (+ ytimg fallback), file:// and content://
                        val bmp = app.artworkLoader.loadBlocking(url, 512)
                        if (bmp != null) {
                            val accent = WidgetArtRenderer.extractAccent(bmp)
                            cachedUrl = url
                            cachedRawArt = bmp
                            cachedAccent = accent
                            cachedBarBackdropKey = ""
                            cachedHeroBackdropKey = ""
                            cachedCoverKey = ""
                            cachedBrandKey = ""
                            cachedPlayBtnKey = ""
                            lastFullBarKey = ""
                            lastFullHeroKey = ""
                            if (currentSnapshot.artworkUrl == url) {
                                pushAll(context, manager, barIds, heroIds, currentSnapshot, bmp, accent)
                            }
                        }
                    } finally {
                        if (inFlightUrl == url) inFlightUrl = null
                    }
                }
            }
        }

        private fun pushAll(
            context: Context,
            manager: AppWidgetManager,
            barIds: IntArray,
            heroIds: IntArray,
            snapshot: Snapshot,
            art: Bitmap?,
            accent: Int,
        ) {
            val coverKey = "${cachedUrl.orEmpty()}:${art != null}"
            val brandKey = "$accent:${snapshot.playing}"
            val playKey = "$accent:${snapshot.playing}"
            val readable = WidgetArtRenderer.readableAccent(accent)
            // Keep the wave phase constant on widgets so the ribbon never teleports between IPC updates;
            // only the diamond playhead and played curve glide smoothly forward.
            val fraction = if (snapshot.durationMs > 0L) {
                (snapshot.elapsedMs.toFloat() / snapshot.durationMs).coerceIn(0f, 1f)
            } else 0f

            val openIntent by lazy {
                PendingIntent.getActivity(
                    context,
                    100,
                    Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

            if (barIds.isNotEmpty()) {
                val barFullKey = "${cachedUrl.orEmpty()}:${art != null}:${snapshot.playing}:$accent:${snapshot.title}:${snapshot.artist}"
                val barProgress = WidgetArtRenderer.renderProgressBar(480, 26, fraction, accent, phase = 0, playing = snapshot.playing)
                if (barFullKey == lastFullBarKey && cachedBarBackdrop != null) {
                    // Lightweight partial update (~48 KB) — zero backdrop/cover flicker
                    val delta = RemoteViews(context.packageName, R.layout.widget_orphic).apply {
                        setImageViewBitmap(R.id.widget_progress, barProgress)
                    }
                    for (id in barIds) manager.partiallyUpdateAppWidget(id, delta)
                } else {
                    if (coverKey != cachedCoverKey || cachedBarCover == null) {
                        cachedBarCover = WidgetArtRenderer.renderRoundedCover(144, 30f, art)
                    }
                    if (brandKey != cachedBrandKey || cachedBrandBadge == null) {
                        cachedBrandBadge = WidgetArtRenderer.renderBrandBadge(context, accent, snapshot.playing)
                        cachedBrandKey = brandKey
                    }
                    if (playKey != cachedPlayBtnKey || cachedBarPlayBtn == null) {
                        cachedBarPlayBtn = WidgetArtRenderer.renderPlayButton(128, snapshot.playing, accent)
                    }
                    val backdropKey = "${cachedUrl.orEmpty()}:${art != null}:${snapshot.playing}:$accent"
                    if (backdropKey != cachedBarBackdropKey || cachedBarBackdrop == null) {
                        cachedBarBackdrop = WidgetArtRenderer.renderBackdrop(
                            width = 600,
                            height = 152,
                            cornerRadius = 38f,
                            artwork = art,
                            accentArgb = accent,
                            playing = snapshot.playing,
                            hero = false,
                        )
                        cachedBarBackdropKey = backdropKey
                    }
                    val views = RemoteViews(context.packageName, R.layout.widget_orphic).apply {
                        setImageViewBitmap(R.id.widget_backdrop, cachedBarBackdrop)
                        setImageViewBitmap(R.id.widget_art, cachedBarCover)
                        setImageViewBitmap(R.id.widget_brand, cachedBrandBadge)
                        setTextViewText(R.id.widget_title, snapshot.title)
                        setTextViewText(R.id.widget_artist, snapshot.artist)
                        setImageViewBitmap(R.id.widget_toggle, cachedBarPlayBtn)
                        setImageViewBitmap(R.id.widget_progress, barProgress)
                        setOnClickPendingIntent(R.id.widget_root, openIntent)
                        setOnClickPendingIntent(R.id.widget_meta, openIntent)
                        setOnClickPendingIntent(R.id.widget_art, openIntent)
                        setOnClickPendingIntent(R.id.widget_prev, actionIntent(context, ACTION_PREV, 101))
                        setOnClickPendingIntent(R.id.widget_toggle, actionIntent(context, ACTION_TOGGLE, 102))
                        setOnClickPendingIntent(R.id.widget_next, actionIntent(context, ACTION_NEXT, 103))
                    }
                    for (id in barIds) manager.updateAppWidget(id, views)
                    lastFullBarKey = barFullKey
                }
            }

            if (heroIds.isNotEmpty()) {
                val heroFullKey = "${cachedUrl.orEmpty()}:${art != null}:${snapshot.playing}:$accent:${snapshot.title}:${snapshot.artist}:${snapshot.source}"
                val heroProgress = WidgetArtRenderer.renderProgressBar(480, 32, fraction, accent, phase = 0, playing = snapshot.playing)
                val elapsedText = WidgetArtRenderer.formatClock(snapshot.elapsedMs)
                val durationText = if (snapshot.durationMs > 0L) WidgetArtRenderer.formatClock(snapshot.durationMs) else "–:––"
                if (heroFullKey == lastFullHeroKey && cachedHeroBackdrop != null) {
                    val delta = RemoteViews(context.packageName, R.layout.widget_orphic_hero).apply {
                        setImageViewBitmap(R.id.hero_progress, heroProgress)
                        setTextViewText(R.id.hero_elapsed, elapsedText)
                        setTextViewText(R.id.hero_duration, durationText)
                    }
                    for (id in heroIds) manager.partiallyUpdateAppWidget(id, delta)
                } else {
                    if (coverKey != cachedCoverKey || cachedHeroCover == null) {
                        cachedHeroCover = WidgetArtRenderer.renderRoundedCover(180, 34f, art)
                        cachedCoverKey = coverKey
                    }
                    if (brandKey != cachedBrandKey || cachedBrandBadge == null) {
                        cachedBrandBadge = WidgetArtRenderer.renderBrandBadge(context, accent, snapshot.playing)
                        cachedBrandKey = brandKey
                    }
                    if (playKey != cachedPlayBtnKey || cachedHeroPlayBtn == null) {
                        cachedHeroPlayBtn = WidgetArtRenderer.renderPlayButton(140, snapshot.playing, accent)
                        cachedPlayBtnKey = playKey
                    }
                    val backdropKey = "${cachedUrl.orEmpty()}:${art != null}:${snapshot.playing}:$accent"
                    if (backdropKey != cachedHeroBackdropKey || cachedHeroBackdrop == null) {
                        cachedHeroBackdrop = WidgetArtRenderer.renderBackdrop(
                            width = 500,
                            height = 258,
                            cornerRadius = 42f,
                            artwork = art,
                            accentArgb = accent,
                            playing = snapshot.playing,
                            hero = true,
                        )
                        cachedHeroBackdropKey = backdropKey
                    }
                    val views = RemoteViews(context.packageName, R.layout.widget_orphic_hero).apply {
                        setImageViewBitmap(R.id.hero_backdrop, cachedHeroBackdrop)
                        setImageViewBitmap(R.id.hero_art, cachedHeroCover)
                        setImageViewBitmap(R.id.hero_brand, cachedBrandBadge)
                        setTextViewText(R.id.hero_title, snapshot.title)
                        setTextViewText(R.id.hero_artist, snapshot.artist)
                        if (snapshot.source.isNotBlank()) {
                            setViewVisibility(R.id.hero_source, View.VISIBLE)
                            setTextViewText(R.id.hero_source, snapshot.source.uppercase())
                            setTextColor(R.id.hero_source, readable)
                        } else {
                            setViewVisibility(R.id.hero_source, View.GONE)
                        }
                        setImageViewBitmap(R.id.hero_progress, heroProgress)
                        setTextViewText(R.id.hero_elapsed, elapsedText)
                        setTextViewText(R.id.hero_duration, durationText)
                        setImageViewBitmap(R.id.hero_toggle, cachedHeroPlayBtn)
                        setOnClickPendingIntent(R.id.hero_root, openIntent)
                        setOnClickPendingIntent(R.id.hero_meta, openIntent)
                        setOnClickPendingIntent(R.id.hero_art, openIntent)
                        setOnClickPendingIntent(R.id.hero_prev, actionIntent(context, ACTION_PREV, 201))
                        setOnClickPendingIntent(R.id.hero_toggle, actionIntent(context, ACTION_TOGGLE, 202))
                        setOnClickPendingIntent(R.id.hero_next, actionIntent(context, ACTION_NEXT, 203))
                    }
                    for (id in heroIds) manager.updateAppWidget(id, views)
                    lastFullHeroKey = heroFullKey
                }
            } else {
                if (coverKey != cachedCoverKey && cachedBarCover != null) cachedCoverKey = coverKey
                if (playKey != cachedPlayBtnKey && cachedBarPlayBtn != null) cachedPlayBtnKey = playKey
            }
        }

        private fun actionIntent(context: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                code,
                Intent(context, OrphicWidgetProvider::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}
