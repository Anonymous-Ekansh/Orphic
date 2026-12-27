package org.aura.player

import android.app.PendingIntent
import android.content.Intent
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.aura.core.Album
import org.aura.core.Artist
import org.aura.core.AudioSignal
import org.aura.core.Availability
import org.aura.core.BROWSER_USER_AGENT
import org.aura.core.ResolvedStream
import org.aura.core.SpotifyProvider
import org.aura.core.StreamFailure
import org.aura.core.Track
import org.aura.core.YouTubeProvider
import org.aura.core.normalizedVolume
import java.util.concurrent.atomic.AtomicReference

class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private var connectivity: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val lastNetworkId = AtomicReference<String?>(null)
    private val streamMeta = LinkedHashMap<String, ResolvedStream>(24, 0.75f, true)
    private fun putStreamMeta(key: String, stream: ResolvedStream) {
        synchronized(streamMeta) {
            streamMeta[key] = stream
            while (streamMeta.size > 24) {
                val oldest = streamMeta.keys.firstOrNull() ?: break
                streamMeta.remove(oldest)
            }
        }
    }
    private fun getStreamMeta(key: String): ResolvedStream? = synchronized(streamMeta) { streamMeta[key] }
    @Volatile private var normalizeLoudness: Boolean = false
    @Volatile private var mediaCacheEnabled: Boolean = true
    @Volatile private var widgetNotificationEnabled: Boolean = true
    @Volatile private var eqEnabled: Boolean = false
    @Volatile private var eqBands: IntArray = intArrayOf(0, 0, 0, 0, 0)
    @Volatile private var bassBoostStrength: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private val widgetHandler = Handler(Looper.getMainLooper())
    private var widgetTick: Runnable? = null

    private fun releaseEffects() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        equalizer = null
        bassBoost = null
        attachedSessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun applyEffects(sessionId: Int) {
        if (sessionId <= 0) return
        if (attachedSessionId != sessionId) {
            releaseEffects()
            attachedSessionId = sessionId
            equalizer = runCatching { Equalizer(0, sessionId) }.getOrNull()
            bassBoost = runCatching { BassBoost(0, sessionId) }.getOrNull()
        }
        equalizer?.let { eq ->
            runCatching {
                eq.enabled = eqEnabled
                val range = eq.bandLevelRange
                val minLevel = range[0].toInt()
                val maxLevel = range[1].toInt()
                val count = eq.numberOfBands.toInt()
                for (i in 0 until count) {
                    val srcIdx = if (count <= 1) 0 else (i * (eqBands.size - 1)) / (count - 1)
                    val desired = eqBands.getOrElse(srcIdx) { 0 }.coerceIn(minLevel, maxLevel)
                    eq.setBandLevel(i.toShort(), desired.toShort())
                }
            }
        }
        bassBoost?.let { bb ->
            runCatching {
                val strength = bassBoostStrength.coerceIn(0, 1000)
                bb.enabled = eqEnabled && strength > 0
                if (bb.strengthSupported) bb.setStrength(strength.toShort())
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as AuraApp
        val youtube = app.youtube
        val spotify = app.spotify
        // Use the same OkHttp TLS/HTTP2 stack as the resolver probe so Media3 requests match.
        val http = OkHttpDataSource.Factory(app.streamHttpClient)
        val cachedHttp = CacheDataSource.Factory()
            .setCache(app.mediaCache())
            .setUpstreamDataSourceFactory(http)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val remoteSwitcher = DataSource.Factory {
            if (mediaCacheEnabled) cachedHttp.createDataSource() else http.createDataSource()
        }
        val direct = DefaultDataSource.Factory(this, remoteSwitcher)
        // Resolve each remote track when Media3 opens it. YouTube links and Spotify
        // metadata both resolve on demand to a fresh audio stream URL.
        val resolving = ResolvingDataSource.Factory(direct) { spec ->
            val uri = spec.uri
            when {
                uri.scheme == "aura" && uri.host in setOf("youtube", "youtube-video") -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val stream = runBlocking(Dispatchers.IO) { youtube.resolveStream(id) }
                    if (stream == null) {
                        throw StreamException(youtube.failure(id) ?: StreamFailure.Missing)
                    }
                    putStreamMeta("${YouTubeProvider.NAME}:$id", stream)
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "aura" && uri.host in setOf("spotify", "spotify-video") -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val track = Track(
                        id = id,
                        provider = SpotifyProvider.NAME,
                        title = uri.getQueryParameter("title").orEmpty(),
                        artist = Artist(uri.getQueryParameter("artist").orEmpty().ifBlank { "Online" }),
                        album = uri.getQueryParameter("album")?.let { Album(it) },
                        durationMs = uri.getQueryParameter("duration")?.toLongOrNull() ?: 0L,
                        artwork = uri.getQueryParameter("artwork"),
                        availability = Availability.Stream,
                    )
                    val stream = runBlocking(Dispatchers.IO) { spotify.resolveStream(track) }
                    if (stream == null) {
                        throw StreamException(spotify.failure(id) ?: StreamFailure.NoMatch)
                    }
                    putStreamMeta("${SpotifyProvider.NAME}:$id", stream)
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "https" -> spec.buildUpon()
                    .setHttpRequestHeaders(mapOf("User-Agent" to BROWSER_USER_AGENT))
                    .build()
                else -> spec
            }
        }
        val media = DefaultMediaSourceFactory(resolving).setLoadErrorHandlingPolicy(StreamPolicy())
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(media)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        fun applyLoudness(exo: ExoPlayer) {
            val mediaId = exo.currentMediaItem?.mediaId
            val db = mediaId?.let(::getStreamMeta)?.loudnessDb
            exo.volume = if (normalizeLoudness) normalizedVolume(db) else 1.0f
        }
        fun publishSignal(exo: ExoPlayer) {
            applyLoudness(exo)
            val mediaId = exo.currentMediaItem?.mediaId
            val meta = mediaId?.let(::getStreamMeta)
            val fmt = exo.audioFormat
            val bitrateKbps = when {
                fmt != null && fmt.bitrate > 0 -> fmt.bitrate / 1000
                fmt != null && fmt.averageBitrate > 0 -> fmt.averageBitrate / 1000
                meta != null && meta.bitrateBps > 0 -> (meta.bitrateBps / 1000L).toInt()
                else -> null
            }
            mutableSignal.value = AudioSignal(
                codec = fmt?.codecs,
                mimeType = fmt?.sampleMimeType ?: meta?.mimeType?.substringBefore(';'),
                bitrateKbps = bitrateKbps,
                sampleRateHz = fmt?.sampleRate?.takeIf { it != Format.NO_VALUE && it > 0 },
                channels = fmt?.channelCount?.takeIf { it != Format.NO_VALUE && it > 0 },
                sourceClient = meta?.client,
                loudnessDb = meta?.loudnessDb,
                audioSessionId = exo.audioSessionId,
            )
        }
        fun publishWidget(exo: ExoPlayer) {
            val item = exo.currentMediaItem
            val meta = item?.mediaMetadata
            val provider = meta?.extras?.getString("provider").orEmpty()
            val duration = exo.duration.takeIf { it > 0L }
                ?: meta?.extras?.getLong("duration")?.takeIf { it > 0L }
                ?: 0L
            val snap = OrphicWidgetProvider.Snapshot(
                title = meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Orphic",
                artist = meta?.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Tap to listen",
                source = provider,
                playing = exo.playWhenReady && exo.playbackState != Player.STATE_ENDED && exo.playerError == null,
                elapsedMs = exo.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                artworkUrl = meta?.artworkUri?.toString(),
            )
            OrphicWidgetProvider.updateAll(this@PlaybackService, snap)
            if (widgetNotificationEnabled) {
                OrphicWidgetProvider.updateWidgetNotification(this@PlaybackService, snap, true)
            } else {
                OrphicWidgetProvider.cancelWidgetNotification(this@PlaybackService)
            }
            val tick = widgetTick
            if (tick != null) widgetHandler.removeCallbacks(tick)
            if (exo.isPlaying && (OrphicWidgetProvider.hasAnyWidget(this@PlaybackService) || widgetNotificationEnabled)) {
                val next = Runnable { publishWidget(exo) }
                widgetTick = next
                widgetHandler.postDelayed(next, 1_500L)
            }
        }
        activePlayerRef = java.lang.ref.WeakReference(player)
        // Handle HTTP stream failures inside the service so caches and client cooldowns stay
        // accurate even when the UI activity is stopped or backgrounded.
        player.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                publishSignal(player)
                publishWidget(player)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                publishSignal(player)
                publishWidget(player)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) = publishWidget(player)
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = publishWidget(player)
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                applyEffects(audioSessionId)
                publishSignal(player)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) publishSignal(player)
                publishWidget(player)
            }
            override fun onPlayerError(error: PlaybackException) {
                val item = player.currentMediaItem ?: return
                val extras = item.mediaMetadata.extras
                val provider = extras?.getString("provider").orEmpty()
                val trackId = extras?.getString("trackId") ?: return
                val info = error.failedHttpInfo(System.currentTimeMillis())
                val msg = "stage=media3 provider=$provider ref=*${trackId.takeLast(4)} code=${error.errorCode} http=${info?.status ?: "-"} expired=${info?.urlExpired ?: "-"}"
                app.recordDiagnostic(msg)
                if (info == null) return
                when (provider) {
                    YouTubeProvider.NAME -> youtube.onStreamHttpError(trackId, info.status, info.urlExpired)
                    SpotifyProvider.NAME -> spotify.onStreamHttpError(
                        Track(
                            id = trackId,
                            provider = SpotifyProvider.NAME,
                            title = item.mediaMetadata.title?.toString().orEmpty(),
                            artist = Artist(item.mediaMetadata.artist?.toString().orEmpty()),
                            availability = Availability.Stream,
                        ),
                        info.status,
                        info.urlExpired,
                    )
                }
            }
        })
        connectivity = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val id = network.toString()
                val previous = lastNetworkId.getAndSet(id)
                if (previous != null && previous != id) {
                    youtube.onNetworkChanged()
                }
            }
        }
        networkCallback = callback
        runCatching { connectivity?.registerDefaultNetworkCallback(callback) }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setBitmapLoader(app.artworkLoader.asMedia3Loader())
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(SessionCommand(CMD_SKIP_SILENCE, Bundle.EMPTY))
                        .add(SessionCommand(CMD_LOUDNESS_NORM, Bundle.EMPTY))
                        .add(SessionCommand(CMD_EQ_UPDATE, Bundle.EMPTY))
                        .add(SessionCommand(CMD_CACHE_ENABLED, Bundle.EMPTY))
                        .add(SessionCommand(CMD_WIDGET_NOTIF, Bundle.EMPTY))
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(commands)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ) = if (controller.packageName == packageName && customCommand.customAction == CMD_SKIP_SILENCE) {
                    (session.player as? ExoPlayer)?.skipSilenceEnabled = args.getBoolean(ARG_ENABLED, false)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else if (controller.packageName == packageName && customCommand.customAction == CMD_LOUDNESS_NORM) {
                    normalizeLoudness = args.getBoolean(ARG_ENABLED, false)
                    (session.player as? ExoPlayer)?.let(::applyLoudness)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else if (controller.packageName == packageName && customCommand.customAction == CMD_EQ_UPDATE) {
                    eqEnabled = args.getBoolean(ARG_ENABLED, false)
                    args.getIntArray(ARG_BANDS)?.let { if (it.size >= 5) eqBands = it.copyOf(5) }
                    bassBoostStrength = args.getInt(ARG_BASS, 0)
                    (session.player as? ExoPlayer)?.audioSessionId?.let(::applyEffects)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else if (controller.packageName == packageName && customCommand.customAction == CMD_CACHE_ENABLED) {
                    mediaCacheEnabled = args.getBoolean(ARG_ENABLED, true)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else if (controller.packageName == packageName && customCommand.customAction == CMD_WIDGET_NOTIF) {
                    widgetNotificationEnabled = args.getBoolean(ARG_ENABLED, true)
                    if (!widgetNotificationEnabled) {
                        OrphicWidgetProvider.cancelWidgetNotification(this@PlaybackService)
                    } else {
                        (session.player as? ExoPlayer)?.let(::publishWidget)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else {
                    super.onCustomCommand(session, controller, customCommand, args)
                }

                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: List<MediaItem>,
                ) = Futures.immediateFuture(
                    if (controller.packageName != packageName) emptyList()
                    else mediaItems.mapNotNull { item ->
                        val uri = item.requestMetadata.mediaUri ?: return@mapNotNull null
                        val allowed = when (uri.scheme) {
                            "content", "https" -> true
                            "file" -> runCatching {
                                val downloadsRoot = java.io.File(filesDir, "downloads").canonicalPath
                                val targetPath = java.io.File(uri.path.orEmpty()).canonicalPath
                                targetPath.startsWith("$downloadsRoot/")
                            }.getOrDefault(false)
                            "aura" -> uri.host in setOf("youtube", "spotify", "youtube-video", "spotify-video") && !uri.lastPathSegment.isNullOrEmpty()
                            else -> false
                        }
                        if (!allowed) return@mapNotNull null
                        item.buildUpon().setUri(uri).build()
                    }
                )
            }).build()
    }

    companion object {
        const val CMD_SKIP_SILENCE = "org.aura.player.SKIP_SILENCE"
        const val CMD_LOUDNESS_NORM = "org.aura.player.LOUDNESS_NORM"
        const val CMD_EQ_UPDATE = "org.aura.player.EQ_UPDATE"
        const val CMD_CACHE_ENABLED = "org.aura.player.CACHE_ENABLED"
        const val CMD_WIDGET_NOTIF = "org.aura.player.WIDGET_NOTIF"
        const val ARG_ENABLED = "enabled"
        const val ARG_BANDS = "bands"
        const val ARG_BASS = "bass"
        private val mutableSignal = MutableStateFlow(AudioSignal())
        val activeSignal = mutableSignal.asStateFlow()
        @Volatile private var activePlayerRef: java.lang.ref.WeakReference<ExoPlayer>? = null

        fun dispatchWidgetAction(action: String): Boolean {
            val exo = activePlayerRef?.get() ?: return false
            when (action) {
                OrphicWidgetProvider.ACTION_TOGGLE -> {
                    if (exo.isPlaying) exo.pause() else {
                        if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0)
                        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
                        exo.play()
                    }
                }
                OrphicWidgetProvider.ACTION_PREV -> {
                    if (exo.currentPosition > 3000L || !exo.hasPreviousMediaItem()) exo.seekTo(0)
                    else exo.seekToPreviousMediaItem()
                }
                OrphicWidgetProvider.ACTION_NEXT -> {
                    if (exo.hasNextMediaItem()) exo.seekToNextMediaItem()
                }
                else -> return false
            }
            return true
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session.player
        if (!player.playWhenReady || player.playbackState == Player.STATE_ENDED ||
            player.playbackState == Player.STATE_IDLE) stopSelf()
    }

    override fun onDestroy() {
        widgetTick?.let { widgetHandler.removeCallbacks(it) }
        widgetTick = null
        activePlayerRef = null
        OrphicWidgetProvider.cancelWidgetNotification(this)
        synchronized(streamMeta) { streamMeta.clear() }
        releaseEffects()
        networkCallback?.let { callback ->
            runCatching { connectivity?.unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        session.player.release()
        session.release()
        super.onDestroy()
    }
}
