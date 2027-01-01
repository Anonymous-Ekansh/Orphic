package org.aura.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.common.PlaybackParameters
import org.aura.core.ListeningStore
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
import org.aura.core.Capability
import org.aura.core.ResolvedStream
import org.aura.core.SpotifyProvider
import org.aura.core.StreamFailure
import org.aura.core.Track
import org.aura.core.YouTubeProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.aura.core.SleepTimer

class PlaybackService : MediaLibraryService() {
    private lateinit var session: MediaLibrarySession
    private lateinit var continuity: PlaybackContinuity
    private lateinit var resume: QueueResume
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val localCopies = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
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
    @Volatile private var mediaCacheEnabled: Boolean = false
    private lateinit var fade: Crossfade
    private lateinit var bluetooth: BluetoothResume
    private val widgetHandler = Handler(Looper.getMainLooper())
    private var screenReceiver: android.content.BroadcastReceiver? = null
    private var widgetTick: Runnable? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val app = application as AuraApp
        val youtube = app.youtube
        val spotify = app.spotify
        // Use the same OkHttp TLS/HTTP2 stack as the resolver probe so Media3 requests match.
        val http = OkHttpDataSource.Factory(app.streamHttpClient)
        // The session only accepts this provider's own IDs. Disk storage requires a
        // separate provider capability in addition to the listener's preference.
        val remoteSwitcher = DataSource.Factory {
            if (mediaCacheEnabled && Capability.DiskCache in youtube.capabilities) {
                CacheDataSource.Factory().setCache(app.mediaCache())
                    .setUpstreamDataSourceFactory(http)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()
            } else http.createDataSource()
        }
        val direct = DefaultDataSource.Factory(this, remoteSwitcher)
        val resolving = ResolvingDataSource.Factory(direct) resolve@{ spec ->
            val uri = spec.uri
            when {
                uri.scheme == "aura" && uri.host in setOf("youtube", "youtube-video", "offline") -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val key = "${YouTubeProvider.NAME}:$id"
                    OfflineDownloads.existingAudio(filesDir.resolve("downloads"), key)?.let { file ->
                        val previous = synchronized(streamMeta) { streamMeta.remove(key) }
                        if (localCopies.size >= 64) localCopies.clear()
                        localCopies.add(key)
                        if (previous != null && spec.position != 0L) throw RenditionChanged()
                        return@resolve spec.withUri(Uri.fromFile(file))
                    }
                    // A file can disappear after a successful scan or before a restored queue plays.
                    if (app.preferences.offlineMode || uri.host == "offline") throw java.io.FileNotFoundException("Offline copy unavailable")
                    val stream = runBlocking(Dispatchers.IO) { youtube.resolveStream(id) }
                    if (stream == null) {
                        throw StreamException(youtube.failure(id) ?: StreamFailure.Missing)
                    }
                    val previous = getStreamMeta(key)
                    val wasLocal = localCopies.remove(key)
                    putStreamMeta(key, stream)
                    if (spec.position != 0L && (wasLocal || (previous != null &&
                            (previous.itag != stream.itag || previous.mimeType != stream.mimeType ||
                                previous.bitrateBps != stream.bitrateBps)))) throw RenditionChanged()
                    val remote = Uri.parse(stream.url)
                    // Keep signed URLs out of the cache index and separate encoder revisions.
                    val revision = remote.getQueryParameter("lmt")?.toLongOrNull() ?: stream.expiresAtMs
                    spec.buildUpon()
                        .setKey(listOf(key, stream.itag, stream.bitrateBps, revision).joinToString(":"))
                        .setUri(remote)
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                uri.scheme == "aura" && uri.host in setOf("spotify", "spotify-video") -> {
                    val id = uri.lastPathSegment.orEmpty()
                    val key = "${SpotifyProvider.NAME}:$id"
                    OfflineDownloads.existingAudio(filesDir.resolve("downloads"), key)?.let { file ->
                        val previous = synchronized(streamMeta) { streamMeta.remove(key) }
                        if (localCopies.size >= 64) localCopies.clear()
                        localCopies.add(key)
                        if (previous != null && spec.position != 0L) throw RenditionChanged()
                        return@resolve spec.withUri(Uri.fromFile(file))
                    }
                    if (app.preferences.offlineMode || uri.getQueryParameter("offline") == "1") {
                        throw java.io.FileNotFoundException("Offline copy unavailable")
                    }
                    val track = Track(
                        id = id,
                        provider = SpotifyProvider.NAME,
                        title = uri.getQueryParameter("title").orEmpty(),
                        artist = Artist(uri.getQueryParameter("artist").orEmpty().ifBlank { "Spotify" }),
                        album = uri.getQueryParameter("album")?.let { Album(it) },
                        durationMs = uri.getQueryParameter("duration")?.toLongOrNull() ?: 0L,
                        artwork = uri.getQueryParameter("artwork"),
                        availability = Availability.Stream,
                    )
                    val stream = runBlocking(Dispatchers.IO) { spotify.resolveStream(track) }
                    if (stream == null) {
                        throw StreamException(spotify.failure(id) ?: StreamFailure.NoMatch)
                    }
                    val previous = synchronized(streamMeta) { streamMeta[key] }
                    val wasLocal = localCopies.remove(key)
                    putStreamMeta(key, stream)
                    if (spec.position != 0L && (wasLocal || (previous != null &&
                            (previous.itag != stream.itag || previous.mimeType != stream.mimeType ||
                                previous.bitrateBps != stream.bitrateBps)))) throw RenditionChanged()
                    val remote = Uri.parse(stream.url)
                    // Keep signed URLs out of the cache index and separate encoder revisions.
                    val revision = remote.getQueryParameter("lmt")?.toLongOrNull() ?: stream.expiresAtMs
                    spec.buildUpon()
                        .setKey(listOf(key, stream.itag, stream.bitrateBps, revision).joinToString(":"))
                        .setUri(remote)
                        .setHttpRequestHeaders(stream.headers)
                        .build()
                }
                else -> spec
            }
        }
        val levels = java.util.WeakHashMap<ExoPlayer, TrackLevel>()
        fun buildDeck(focus: Boolean): Deck {
            val level = TrackLevel()
            val buffer = MusicBuffer(localCopies) { youtube.audioQuality == org.aura.core.AudioQuality.DataSaver }
            val media = DefaultMediaSourceFactory(resolving).setLoadErrorHandlingPolicy(StreamPolicy())
            val exo = ExoPlayer.Builder(this, SoundRenderers(this, app.sound, level).setEnableDecoderFallback(true))
                .setLoadControl(buffer)
                .setMediaSourceFactory(media)
                .setAudioAttributes(AudioAttributes.DEFAULT, focus)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()
            levels[exo] = level
            exo.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    val db = exo.currentMediaItem?.mediaId?.let(::getStreamMeta)?.loudnessDb
                    level.configure(exo.audioFormat, db, normalizeLoudness)
                }
            })
            return Deck(exo, buffer)
        }
        val initial = buildDeck(true)
        var player = initial.player
        fun gain(exo: ExoPlayer): Float {
            if (::bluetooth.isInitialized && bluetooth.muted) return 0f
            val db = exo.currentMediaItem?.mediaId?.let(::getStreamMeta)?.loudnessDb
            val base = levels[exo]?.configure(exo.audioFormat, db, normalizeLoudness) ?: 1f
            return (base * app.appVolume.value).coerceIn(0f, 1f)
        }
        fun publishSignal(exo: ExoPlayer) {
            fade.applyVolume(exo)
            val mediaId = exo.currentMediaItem?.mediaId
            val meta = mediaId?.let(::getStreamMeta)?.takeIf { exo.playbackState == Player.STATE_READY }
            val fmt = exo.audioFormat?.takeIf { exo.playbackState == Player.STATE_READY }
            val bitrateKbps = when {
                fmt != null && fmt.bitrate > 0 -> fmt.bitrate / 1000
                fmt != null && fmt.averageBitrate > 0 -> fmt.averageBitrate / 1000
                meta != null && meta.bitrateBps > 0 -> (meta.bitrateBps / 1000L).toInt()
                else -> null
            }
            app.sound.syncBitPerfect(exo.audioSessionId, exo.isPlaying && fmt != null &&
                !normalizeLoudness && !exo.skipSilenceEnabled && exo.volume == 1f &&
                exo.playbackParameters == PlaybackParameters.DEFAULT)
            val profile = app.sound.state.value.profile
            val outFmt = app.sound.outputFormat
            mutableSignal.value = AudioSignal(
                bitDepth = when (fmt?.pcmEncoding) {
                    C.ENCODING_PCM_16BIT -> 16
                    C.ENCODING_PCM_24BIT -> 24
                    C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
                    else -> null
                },
                floatPcm = fmt?.pcmEncoding == C.ENCODING_PCM_FLOAT,
                eqActive = profile.enabled || profile.balance != 0 || profile.mono || profile.vocalReductionActive,
                codec = fmt?.codecs,
                mimeType = fmt?.sampleMimeType,
                bitrateKbps = bitrateKbps,
                sampleRateHz = fmt?.sampleRate?.takeIf { it != Format.NO_VALUE && it > 0 },
                channels = fmt?.channelCount?.takeIf { it != Format.NO_VALUE && it > 0 },
                sourceClient = meta?.client,
                loudnessDb = meta?.loudnessDb,
                audioSessionId = exo.audioSessionId,
                normalization = levels[exo]?.mode,
                replayGainDb = levels[exo]?.replayGain?.takeIf { fmt != null },
                localCopy = mediaId != null && mediaId in localCopies,
                outputDevice = app.sound.routeLabel,
                bitPerfect = app.sound.bitPerfectActive,
                outputSampleRateHz = outFmt?.sampleRateHz,
                outputBitDepth = outFmt?.bitDepth,
                outputFloatPcm = outFmt?.floatPcm ?: false,
                outputChannels = outFmt?.channels,
                outputMixerVerified = outFmt?.mixerVerified ?: false,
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
            val tick = widgetTick
            if (tick != null) widgetHandler.removeCallbacks(tick)
            if (exo.isPlaying && getSystemService(android.os.PowerManager::class.java)?.isInteractive != false && OrphicWidgetProvider.hasAnyWidget(this@PlaybackService)) {
                val next = Runnable { publishWidget(exo) }
                widgetTick = next
                widgetHandler.postDelayed(next, 1_500L)
            }
        }
        screenReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
                if (player.isPlaying) publishWidget(player)
            }
        }
        registerReceiver(screenReceiver, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_ON))
        activePlayerRef = java.lang.ref.WeakReference(player)
        // Handle HTTP stream failures inside the service so caches and client cooldowns stay
        // accurate even when the UI activity is stopped or backgrounded.
        val playingItem = kotlinx.coroutines.flow.MutableStateFlow<MediaItem?>(null)
        serviceScope.launch {
            var lastId: String? = null
            var segments = emptyList<org.aura.core.SponsorSegment>()
            kotlinx.coroutines.flow.combine(app.skipIntros, app.pauseHistory, playingItem) { enabled, paused, item ->
                item?.takeIf { enabled && paused == false && it.queueMode() != org.aura.core.QueueMode.Offline &&
                    it.requestMetadata.mediaUri?.host == "youtube" }
            }.collectLatest { item ->
                val id = item?.requestMetadata?.mediaUri?.lastPathSegment ?: return@collectLatest
                if (id != lastId) {
                    segments = withContext(Dispatchers.IO) { app.segments.segments(id) }
                    lastId = id
                }
                while (segments.isNotEmpty() && player.isPlaying && player.currentMediaItem == item) {
                    if (player.isCurrentMediaItemSeekable && player.duration > 0) {
                        org.aura.core.activeSponsorSkipMs(segments, player.currentPosition)
                            ?.takeIf { it <= player.duration }?.let { player.seekTo(it) }
                    }
                    delay(350L)
                }
            }
        }
        val listener = object : Player.Listener {
            private var lastShuffle: String? = null

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED || player.mediaItemCount == 0) return
                val request = player.getMediaItemAt(0).mediaMetadata.extras?.getString(SHUFFLE_REQUEST) ?: return
                if (lastShuffle == request) return
                lastShuffle = request
                val order = org.aura.core.initialShuffle(player.mediaItemCount, player.currentMediaItemIndex)
                player.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(order, System.nanoTime()))
            }

            override fun onTracksChanged(tracks: Tracks) {
                publishSignal(player)
                publishWidget(player)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                app.playingTrack = mediaItem?.asTrack()
                playingItem.value = mediaItem.takeIf { player.isPlaying }
                publishSignal(player)
                publishWidget(player)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playingItem.value = player.currentMediaItem.takeIf { isPlaying }
                publishWidget(player)
                publishSignal(player)
            }
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = publishSignal(player)
            override fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) = publishSignal(player)
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM &&
                    app.sleepTimer.value == SleepTimer.EndOfTrack) app.sleepTimer.value = SleepTimer.Off
                publishWidget(player)
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                publishSignal(player)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                publishSignal(player)
                if (playbackState == Player.STATE_ENDED && app.sleepTimer.value == SleepTimer.EndOfTrack)
                    app.sleepTimer.value = SleepTimer.Off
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
        }
        var timing: PlaybackTiming? = null
        fun bind(deck: Deck) {
            playingItem.value = player.currentMediaItem.takeIf { player.isPlaying }
            if (BuildConfig.DEBUG) {
                timing = PlaybackTiming(player, localCopies, app::recordDiagnostic).also(player::addAnalyticsListener)
            }
            player.addListener(listener)
            continuity = PlaybackContinuity(app, player, deck.buffer, serviceScope)
            resume = QueueResume(app, player)
            bluetooth = BluetoothResume(app, player) { fade.applyVolume(player) }
        }
        fade = Crossfade(app, serviceScope, { player }, { buildDeck(false) }, { deck ->
            player.removeListener(listener)
            timing?.let(player::removeAnalyticsListener)
            continuity.close()
            resume.close()
            bluetooth.close()
            player = deck.player
            activePlayerRef = java.lang.ref.WeakReference(player)
            bind(deck)
            session.setPlayer(player)
            publishSignal(player)
            publishWidget(player)
        }, ::gain)
        bind(initial)
        fade.start()
        app.sound.onRouteChanged = { publishSignal(player) }
        serviceScope.launch {
            app.sound.state.collectLatest { publishSignal(player) }
        }
        serviceScope.launch {
            app.appVolume.collectLatest {
                fade.applyVolume(player)
                publishSignal(player)
            }
        }
        serviceScope.launch {
            app.sleepTimer.collectLatest { timer ->
                player.pauseAtEndOfMediaItems = timer == SleepTimer.EndOfTrack
                val minutes = timer.minutes ?: return@collectLatest
                if (minutes > 0) {
                    delay(minutes * 60_000L)
                    player.pause()
                    app.sleepTimer.value = SleepTimer.Off
                }
            }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val library = object : CarLibrary(app, serviceScope) {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult {
                if (!own(controller)) return super.onConnect(session, controller)
                val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    .add(SessionCommand(CMD_SKIP_SILENCE, Bundle.EMPTY))
                    .add(SessionCommand(CMD_LOUDNESS_NORM, Bundle.EMPTY))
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
            ) = if (own(controller) && customCommand.customAction == CMD_SKIP_SILENCE) {
                (session.player as? ExoPlayer)?.skipSilenceEnabled = args.getBoolean(ARG_ENABLED, false)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            } else if (own(controller) && customCommand.customAction == CMD_LOUDNESS_NORM) {
                normalizeLoudness = args.getBoolean(ARG_ENABLED, false)
                publishSignal(player)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            } else if (own(controller) && customCommand.customAction == CMD_CACHE_ENABLED) {
                mediaCacheEnabled = args.getBoolean(ARG_ENABLED, false)
                Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            } else {
                super.onCustomCommand(session, controller, customCommand, args)
            }
        }
        session = MediaLibrarySession.Builder(this, player, library)
            .setSessionActivity(open)
            .setBitmapLoader(app.artworkLoader.asMedia3Loader())
            .build()
        library.watch(session)
        // A car can start the service without ever opening MainActivity.
        if (app.pauseHistory.value == null) serviceScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { ListeningStore(app.filesDir.resolve("listening.json")).read() }.getOrNull()
            } ?: return@launch
            if (app.pauseHistory.value != null) return@launch
            app.pauseHistory.value = saved.pauseHistory
            app.sound.legacy(saved)
            app.setAudioQuality(saved.audioQuality, saved.mobileAudioQuality)
            mediaCacheEnabled = saved.mediaCacheEnabled && saved.cachePermissionConfirmed
            normalizeLoudness = saved.loudnessNormalization
            player.skipSilenceEnabled = saved.skipSilence
            player.playbackParameters = PlaybackParameters(saved.playbackSpeed.coerceIn(.5f, 2.5f),
                saved.playbackPitch.coerceIn(.5f, 2f))
            publishSignal(player)
        }
    }

    companion object {
        const val CMD_SKIP_SILENCE = "org.aura.player.SKIP_SILENCE"
        const val CMD_LOUDNESS_NORM = "org.aura.player.LOUDNESS_NORM"
        const val CMD_CACHE_ENABLED = "org.aura.player.CACHE_ENABLED"
        const val ARG_ENABLED = "enabled"
        private val mutableSignal = MutableStateFlow(AudioSignal())
        val activeSignal = mutableSignal.asStateFlow()
        @Volatile private var activePlayerRef: java.lang.ref.WeakReference<ExoPlayer>? = null

        fun busy(): Boolean = activePlayerRef?.get()?.let { it.playWhenReady || it.isLoading } == true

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
            (player.playbackState == Player.STATE_IDLE && !continuity.recovering)) stopSelf()
    }

    override fun onDestroy() {
        (application as AuraApp).playingTrack = null
        widgetTick?.let { widgetHandler.removeCallbacks(it) }
        widgetTick = null
        screenReceiver?.let { unregisterReceiver(it) }
        activePlayerRef = null
        synchronized(streamMeta) { streamMeta.clear() }
        fade.close()
        bluetooth.close()
        (application as AuraApp).sound.onRouteChanged = null
        (application as AuraApp).sound.clearBitPerfect()
        mutableSignal.value = AudioSignal()
        continuity.close()
        resume.close()
        serviceScope.cancel()
        (application as AuraApp).sleepTimer.value = SleepTimer.Off
        session.player.release()
        session.release()
        super.onDestroy()
    }
}
