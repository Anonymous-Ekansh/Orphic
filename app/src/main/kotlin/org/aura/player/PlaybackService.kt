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
import android.view.TextureView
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
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private var connectivity: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val lastNetworkId = AtomicReference<String?>(null)
    private val streamMeta = ConcurrentHashMap<String, ResolvedStream>()
    @Volatile private var normalizeLoudness: Boolean = false
    @Volatile private var mediaCacheEnabled: Boolean = true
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
                uri.scheme == "aura" && uri.host == "youtube" -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val stream = runBlocking(Dispatchers.IO) { youtube.resolveStream(id) }
                    if (stream == null) {
                        throw StreamException(youtube.failure(id) ?: StreamFailure.Missing)
                    }
                    streamMeta["${YouTubeProvider.NAME}:$id"] = stream
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "aura" && uri.host == "youtube-vid-only" -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val stream = runBlocking(Dispatchers.IO) { youtube.resolveVideoStream(id) }
                    if (stream == null) {
                        val reason = youtube.failure(id)?.message ?: "Video isn't available for this track."
                        mutableVideoError.value = reason
                        app.recordDiagnostic("stage=video_only_miss ref=*${id.takeLast(4)} reason=${youtube.failure(id)?.name ?: "-"}")
                        throw StreamException(youtube.failure(id) ?: StreamFailure.Unsupported)
                    }
                    mutableVideoError.value = null
                    app.recordDiagnostic("stage=video_only_ok ref=*${id.takeLast(4)} itag=${stream.itag} client=${stream.client}")
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "aura" && uri.host == "spotify" -> {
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
                    streamMeta["${SpotifyProvider.NAME}:$id"] = stream
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "aura" && uri.host == "spotify-vid-only" -> {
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
                    val stream = runBlocking(Dispatchers.IO) { spotify.resolveVideoStream(track) }
                    if (stream == null) {
                        val reason = spotify.failure(id)?.message ?: "Video isn't available for this track."
                        mutableVideoError.value = reason
                        app.recordDiagnostic("stage=spotify_video_miss ref=*${id.takeLast(4)} reason=${spotify.failure(id)?.name ?: "-"}")
                        throw StreamException(spotify.failure(id) ?: StreamFailure.Unsupported)
                    }
                    mutableVideoError.value = null
                    app.recordDiagnostic("stage=spotify_video_ok ref=*${id.takeLast(4)} itag=${stream.itag} client=${stream.client}")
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
        val videoResolving = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, http)) { spec ->
            val uri = spec.uri
            when {
                uri.scheme == "aura" && uri.host == "youtube-vid-only" -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val stream = runBlocking(Dispatchers.IO) { youtube.resolveVideoStream(id) }
                    if (stream == null) {
                        mutableVideoError.value = youtube.failure(id)?.message ?: "Video isn't available for this track."
                        app.recordDiagnostic("stage=video_only_miss ref=*${id.takeLast(4)}")
                        throw StreamException(youtube.failure(id) ?: StreamFailure.Unsupported)
                    }
                    mutableVideoError.value = null
                    app.recordDiagnostic("stage=video_only_ok ref=*${id.takeLast(4)} itag=${stream.itag} client=${stream.client}")
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "aura" && uri.host == "spotify-vid-only" -> {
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
                    val stream = runBlocking(Dispatchers.IO) { spotify.resolveVideoStream(track) }
                    if (stream == null) {
                        mutableVideoError.value = spotify.failure(id)?.message ?: "Video isn't available for this track."
                        app.recordDiagnostic("stage=spotify_video_miss ref=*${id.takeLast(4)}")
                        throw StreamException(spotify.failure(id) ?: StreamFailure.Unsupported)
                    }
                    mutableVideoError.value = null
                    app.recordDiagnostic("stage=spotify_video_ok ref=*${id.takeLast(4)} itag=${stream.itag} client=${stream.client}")
                    spec.buildUpon()
                        .setUri(Uri.parse(stream.url))
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                else -> spec
            }
        }
        val audioFactory = DefaultMediaSourceFactory(resolving).setLoadErrorHandlingPolicy(StreamPolicy())
        val videoOnlyFactory = DefaultMediaSourceFactory(videoResolving).setLoadErrorHandlingPolicy(StreamPolicy())
        val media = object : MediaSource.Factory {
            override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
                audioFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                videoOnlyFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
                return this
            }

            override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
                audioFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                videoOnlyFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
                return this
            }

            override fun getSupportedTypes(): IntArray = audioFactory.supportedTypes

            override fun createMediaSource(mediaItem: MediaItem): MediaSource {
                val uri = mediaItem.localConfiguration?.uri
                if (uri != null && uri.scheme == "aura" && (uri.host == "youtube-video" || uri.host == "spotify-video")) {
                    val videoHost = if (uri.host == "youtube-video") "youtube-vid-only" else "spotify-vid-only"
                    val audioHost = if (uri.host == "youtube-video") "youtube" else "spotify"
                    val videoItem = mediaItem.buildUpon().setUri(uri.buildUpon().authority(videoHost).build()).build()
                    val audioItem = mediaItem.buildUpon().setUri(uri.buildUpon().authority(audioHost).build()).build()
                    val isProgressive = false
                    return if (isProgressive) videoOnlyFactory.createMediaSource(videoItem)
                    else MergingMediaSource(
                        videoOnlyFactory.createMediaSource(videoItem),
                        audioFactory.createMediaSource(audioItem),
                    )
                }
                return audioFactory.createMediaSource(mediaItem)
            }
        }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(media)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        fun applyLoudness(exo: ExoPlayer) {
            val mediaId = exo.currentMediaItem?.mediaId
            val db = mediaId?.let(streamMeta::get)?.loudnessDb
            exo.volume = if (normalizeLoudness) normalizedVolume(db) else 1.0f
        }
        fun publishSignal(exo: ExoPlayer) {
            applyLoudness(exo)
            val mediaId = exo.currentMediaItem?.mediaId
            val meta = mediaId?.let(streamMeta::get)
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
            OrphicWidgetProvider.updateAll(
                this@PlaybackService,
                OrphicWidgetProvider.Snapshot(
                    title = meta?.title?.toString()?.takeIf { it.isNotBlank() } ?: "Orphic",
                    artist = meta?.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Tap to listen",
                    source = provider,
                    playing = exo.playWhenReady && exo.playbackState != Player.STATE_ENDED && exo.playerError == null,
                    elapsedMs = exo.currentPosition.coerceAtLeast(0L),
                    durationMs = duration,
                    artworkUrl = meta?.artworkUri?.toString(),
                ),
            )
            val tick = widgetTick
            if (tick != null) widgetHandler.removeCallbacks(tick)
            if (exo.isPlaying && OrphicWidgetProvider.hasAnyWidget(this@PlaybackService)) {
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
                mutableVideoRendered.value = false
                mutableVideoError.value = null
                activeVideoView?.get()?.let { player.setVideoTextureView(it) }
                publishSignal(player)
                publishWidget(player)
            }
            override fun onRenderedFirstFrame() {
                mutableVideoRendered.value = true
                mutableVideoError.value = null
                app.recordDiagnostic("stage=video_first_frame")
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
                val uri = item.localConfiguration?.uri
                // If a merged video+audio source fails to fetch video, fall back seamlessly to audio
                // so the song keeps playing and show an honest video unavailable notice.
                if (uri != null && uri.scheme == "aura" && (uri.host == "youtube-video" || uri.host == "spotify-video")) {
                    val audioHost = if (uri.host == "youtube-video") "youtube" else "spotify"
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val wasPlaying = player.playWhenReady
                    mutableVideoError.value = mutableVideoError.value ?: "Video isn't available for this track."
                    app.recordDiagnostic("stage=video_fallback_audio code=${error.errorCode}")
                    val audioOnly = item.buildUpon().setUri(uri.buildUpon().authority(audioHost).build()).build()
                    val idx = player.currentMediaItemIndex
                    if (idx in 0 until player.mediaItemCount) {
                        player.replaceMediaItem(idx, audioOnly)
                        player.seekTo(idx, pos)
                        player.prepare()
                        player.playWhenReady = wasPlaying
                    }
                    return
                }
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
        const val ARG_ENABLED = "enabled"
        const val ARG_BANDS = "bands"
        const val ARG_BASS = "bass"
        private val mutableSignal = MutableStateFlow(AudioSignal())
        val activeSignal = mutableSignal.asStateFlow()
        private val mutableVideoRendered = MutableStateFlow(false)
        val videoRendered = mutableVideoRendered.asStateFlow()
        private val mutableVideoError = MutableStateFlow<String?>(null)
        val videoError = mutableVideoError.asStateFlow()
        @Volatile private var activePlayerRef: java.lang.ref.WeakReference<ExoPlayer>? = null
        @Volatile private var activeVideoView: java.lang.ref.WeakReference<TextureView>? = null

        fun clearVideoError() {
            mutableVideoError.value = null
        }

        fun attachVideoView(view: TextureView?) {
            activeVideoView = view?.let { java.lang.ref.WeakReference(it) }
            val exo = activePlayerRef?.get() ?: return
            exo.setVideoTextureView(view)
        }

        fun detachVideoView(view: TextureView?) {
            if (activeVideoView?.get() === view) activeVideoView = null
            val exo = activePlayerRef?.get() ?: return
            exo.clearVideoTextureView(view)
            mutableVideoRendered.value = false
        }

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
