package org.aura.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request
import org.aura.core.BROWSER_USER_AGENT

/**
 * 4×1 Orphic frosted playback widget built on pure RemoteViews + PendingIntents.
 * Dispatches actions directly to the live PlaybackService when active, or launches the app.
 */
class OrphicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        updateAll(context, currentSnapshot)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action in listOf(ACTION_PREV, ACTION_TOGGLE, ACTION_NEXT)) {
            if (!PlaybackService.dispatchWidgetAction(action)) {
                val launch = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { context.startActivity(launch) }
            }
        }
    }

    data class Snapshot(
        val title: String = "Orphic",
        val artist: String = "Tap to listen",
        val playing: Boolean = false,
        val artworkUrl: String? = null,
    )

    companion object {
        const val ACTION_PREV = "org.aura.player.WIDGET_PREV"
        const val ACTION_TOGGLE = "org.aura.player.WIDGET_TOGGLE"
        const val ACTION_NEXT = "org.aura.player.WIDGET_NEXT"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        @Volatile private var currentSnapshot = Snapshot()
        @Volatile private var cachedUrl: String? = null
        @Volatile private var cachedArt: Bitmap? = null

        fun updateAll(context: Context, snapshot: Snapshot) {
            currentSnapshot = snapshot
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, OrphicWidgetProvider::class.java))
            if (ids.isEmpty()) return

            val art = if (snapshot.artworkUrl != null && snapshot.artworkUrl == cachedUrl) cachedArt else null
            pushViews(context, manager, ids, snapshot, art)

            val url = snapshot.artworkUrl
            if (url != null && url != cachedUrl && (url.startsWith("https://") || url.startsWith("http://"))) {
                val app = context.applicationContext as? AuraApp ?: return
                scope.launch {
                    val bmp = runCatching {
                        val req = Request.Builder().url(url).header("User-Agent", BROWSER_USER_AGENT).build()
                        app.streamHttpClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) return@use null
                            val bytes = res.body?.bytes() ?: return@use null
                            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@use null
                            val scaled = Bitmap.createScaledBitmap(raw, 128, 128, true)
                            if (scaled !== raw) raw.recycle()
                            scaled
                        }
                    }.getOrNull()
                    if (bmp != null) {
                        cachedUrl = url
                        cachedArt = bmp
                        if (currentSnapshot.artworkUrl == url) {
                            pushViews(context, manager, ids, currentSnapshot, bmp)
                        }
                    }
                }
            }
        }

        private fun pushViews(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
            snapshot: Snapshot,
            art: Bitmap?,
        ) {
            val openIntent = PendingIntent.getActivity(
                context,
                100,
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val views = RemoteViews(context.packageName, R.layout.widget_orphic).apply {
                setTextViewText(R.id.widget_title, snapshot.title)
                setTextViewText(R.id.widget_artist, snapshot.artist)
                setImageViewResource(
                    R.id.widget_toggle,
                    if (snapshot.playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                )
                if (art != null) setImageViewBitmap(R.id.widget_art, art)
                else setImageViewResource(R.id.widget_art, R.mipmap.orphic)
                setOnClickPendingIntent(R.id.widget_root, openIntent)
                setOnClickPendingIntent(R.id.widget_meta, openIntent)
                setOnClickPendingIntent(R.id.widget_art, openIntent)
                setOnClickPendingIntent(R.id.widget_prev, actionIntent(context, ACTION_PREV, 101))
                setOnClickPendingIntent(R.id.widget_toggle, actionIntent(context, ACTION_TOGGLE, 102))
                setOnClickPendingIntent(R.id.widget_next, actionIntent(context, ACTION_NEXT, 103))
            }
            for (id in ids) manager.updateAppWidget(id, views)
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
