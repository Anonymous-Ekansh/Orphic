package org.aura.player

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.SurfaceView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.coroutineContext
import org.aura.core.*
import org.aura.ui.Orphic
import org.aura.ui.BrowsePage
import org.aura.ui.ImportSheetState
import org.aura.ui.OrphicOpening
import org.aura.ui.PendingImportConflict
import org.aura.ui.SideBActions
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class MainActivity : ComponentActivity() {
    private var windowReady by mutableStateOf(false)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) windowReady = true
    }

    private val model by viewModels<MusicModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Orphic)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        checkMotion()
        val freshLaunch = savedInstanceState == null
        if (freshLaunch) handleVoiceRequest(intent)
        setContent {
            val picker = rememberLauncherForActivityResult(OpenMultipleDocuments(), model::add)
            val queueExporter = rememberLauncherForActivityResult(CreateDocument("application/json")) {
                if (it != null) model.sendQueue(it)
            }
            val queueImporter = rememberLauncherForActivityResult(OpenDocument()) {
                if (it != null) model.receiveQueue(it)
            }
            val transfer by model.transfer.collectAsStateWithLifecycle()
            val playlistExporter = rememberLauncherForActivityResult(CreateDocument("audio/x-mpegurl"), model::finishPlaylistExport)
            val backupExporter = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
                if (uri != null) model.exportBackup(uri)
            }
            val eqImporter = rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if (uri != null) model.importCurve(uri)
            }
            val backupImporter = rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if (uri != null) model.importBackup(uri)
            }
            val logExporter = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
                if (uri != null) model.exportDiagnostics(uri)
            }
            val historyImporter = rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if (uri != null) model.importHistory(uri)
            }
            val metricsExporter = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
                if (uri != null) model.exportDiscoveryMetrics(uri)
            }
            val notificationPrompt = rememberLauncherForActivityResult(RequestPermission()) { _ ->
                model.refreshPermissions()
            }
            val signInLauncher = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    model.reloadAuth()
                    model.message.value = "YouTube Music account connected."
                }
            }
            val playback by model.engine.state.collectAsStateWithLifecycle()
            val videoDeckState by model.videoDeck.state.collectAsStateWithLifecycle()
            val mergedPlayback = remember(playback, videoDeckState) {
                val key = playback.current?.let { "${it.provider}:${it.id}" }
                val active = playback.videoMode && videoDeckState.activeTrackKey == key
                playback.copy(
                    videoRendered = active && videoDeckState.firstFrameRendered,
                    videoError = videoDeckState.error.takeIf { active },
                    videoAspectRatio = videoDeckState.aspectRatio,
                )
            }
            val dynamicAccent by model.dynamicAccent.collectAsStateWithLifecycle()
            LaunchedEffect(playback.current?.artwork) {
                model.updateArtworkAccent(playback.current?.artwork)
            }
            val permissions by model.permissions.collectAsStateWithLifecycle()
            val authState by model.authState.collectAsStateWithLifecycle()
            val spotifyAuthState by model.spotifyAuthState.collectAsStateWithLifecycle()
            val importState by model.importState.collectAsStateWithLifecycle()
            val monthStats by model.monthStats.collectAsStateWithLifecycle()
            val allStats by model.allStats.collectAsStateWithLifecycle()
            val cacheSizeLabel by model.cacheSizeLabel.collectAsStateWithLifecycle()
            val downloadsLabel by model.downloadsLabel.collectAsStateWithLifecycle()
            val downloadStates by model.downloadStates.collectAsStateWithLifecycle()
            val playlistDownloads by model.playlistDownloads.collectAsStateWithLifecycle()
            val offlineReadiness by model.offlineReadiness.collectAsStateWithLifecycle()
            val lbUser by model.listenBrainzUser.collectAsStateWithLifecycle()
            val lbBusy by model.listenBrainzBusy.collectAsStateWithLifecycle()
            val lbError by model.listenBrainzError.collectAsStateWithLifecycle()
            val lastFmConnected by model.lastFmConnected.collectAsStateWithLifecycle()
            val lastFmError by model.lastFmError.collectAsStateWithLifecycle()
            val analysisRevision by (application as AuraApp).acoustics.revision.collectAsStateWithLifecycle()
            val canHarmonicSort = remember(playback.queue, playback.index, analysisRevision) {
                model.canHarmonicSortQueue(playback)
            }
            val update by model.update.collectAsStateWithLifecycle()
            val updateLabel by model.updateLabel.collectAsStateWithLifecycle()
            val home by model.discovery.feed.collectAsStateWithLifecycle()
            val results by model.results.feed.collectAsStateWithLifecycle()
            val library by model.library.collectAsStateWithLifecycle()
            val message by model.message.collectAsStateWithLifecycle()
            val lyrics by model.lyrics.collectAsStateWithLifecycle()
            val lyricsLoading by model.lyricsLoading.collectAsStateWithLifecycle()
            val translationOptions by model.translationOptions.collectAsStateWithLifecycle()
            val lyricsTranslation by model.lyricsTranslation.collectAsStateWithLifecycle()
            val lyricsTranslating by model.lyricsTranslating.collectAsStateWithLifecycle()
            val related by model.related.collectAsStateWithLifecycle()
            val profileReady by model.profileReady.collectAsStateWithLifecycle()
            val picks by model.picks.collectAsStateWithLifecycle()
            val pickReasons by model.pickReasons.collectAsStateWithLifecycle()
            val dailyMixes by model.dailyMixes.collectAsStateWithLifecycle()
            val mixes by model.mixes.collectAsStateWithLifecycle()
            val selectedMood by model.selectedMood.collectAsStateWithLifecycle()
            val moodFeed by model.moodFeed.collectAsStateWithLifecycle()
            val savedSections by model.forYouSections.collectAsStateWithLifecycle()
            val sessionSection by model.sessionSection.collectAsStateWithLifecycle()
            val forYouLoading by model.forYouLoading.collectAsStateWithLifecycle()
            val forYouNotice by model.forYouNotice.collectAsStateWithLifecycle()
            val recommendationQuality by model.recommendationQuality.collectAsStateWithLifecycle()
            val listening by model.listening.collectAsStateWithLifecycle()
            val pending by model.pendingBackup.collectAsStateWithLifecycle()
            val sleepTimer by model.sleepTimer.collectAsStateWithLifecycle()
            val sideB by model.sideB.collectAsStateWithLifecycle()
            val sideBActions = remember {
                SideBActions(
                    onStart = model::startSideB,
                    onSelectOpener = model::selectSideBOpener,
                    onSelectCloser = model::selectSideBCloser,
                    onChangeCloser = model::changeSideBCloser,
                    onSourceTab = model::setSideBSourceTab,
                    onSearch = model::searchSideB,
                    onMoveIntermediate = model::moveSideBIntermediate,
                    onRemoveIntermediate = model::removeSideBIntermediate,
                    onSwap = model::swapSideBSong,
                    onToggleKeep = model::toggleKeepSideBSong,
                    onRefreshRemaining = model::refreshSideBRemaining,
                    onUndo = model::undoSideB,
                    onToggleWhy = model::toggleSideBWhy,
                    onUpdateOptions = model::updateSideBOptions,
                    onDismissNotice = model::dismissSideBNotice,
                    onPlay = model::playSideB,
                    onSave = model::saveSideBPlaylist,
                    onDismiss = model::closeSideB,
                )
            }
            val defaultLyricsLanguage = remember {
                defaultLyricsTranslationLanguage(resources.configuration.locales[0].toLanguageTag())
            }
            val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val darkTheme = when (listening.themeMode) {
                ThemeMode.Dark, ThemeMode.Amoled -> true
                ThemeMode.Light -> false
                ThemeMode.System -> systemDark
            }
            SideEffect {
                val style = if (darkTheme) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(style, style)
            }
            if (profileReady) Orphic(
                listening, model::change, darkTheme, motionAllowed, sleepTimer, model::setSleepTimer,
                remember(home) { model.discovery.page(home) },
                remember(results) { model.results.page(results) },
                model.sources, model.results::selectSource, model.results::selectFilter, model::search,
                library, mergedPlayback, model.engine,
                { picker.launch(arrayOf("audio/*", "application/x-flac", "application/flac", "application/x-m4a")) }, model::forget, model::more,
                lyrics, lyricsLoading, related,
                message, { model.message.value = null },
                listener = model.listener.collectAsStateWithLifecycle().value,
                savingListener = model.savingListener.collectAsStateWithLifecycle().value,
                listenerError = model.listenerError.collectAsStateWithLifecycle().value,
                saveListener = model::saveListener,
                countAvailable = model.countAvailable,
                onCountChange = model::setListenerCount,
                picks = picks, retryPicks = model::refreshPicks,
                pickReasons = pickReasons,
                dailyMixes = dailyMixes,
                mixes = mixes,
                outputSound = model.sound.state.collectAsStateWithLifecycle().value,
                setSound = model.sound::update,
                removeCurve = model.sound::removeCurve,
                importAutoEq = { eqImporter.launch(arrayOf("text/plain", "application/octet-stream")) },
                openSystemEq = {
                    val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
                        putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                        putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                        val session = playback.signal.audioSessionId
                        if (session > 0) putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                    }
                    runCatching { startActivity(intent) }.onFailure {
                        model.message.value = "No system equalizer found on this device."
                    }
                },
                exportPlaylist = { playlist ->
                    model.exportingPlaylist = playlist
                    playlistExporter.launch(playlist.name.replace('/', '-').take(80) + ".m3u8")
                },
                exportBackup = { backupExporter.launch("orphic-backup.json") },
                importBackup = { backupImporter.launch(arrayOf("application/json", "text/*")) },
                pendingBackupTitle = pending?.let { preview ->
                    if (preview.legacy) "Restore legacy backup?" else "Restore Orphic backup v${preview.version}?"
                },
                pendingBackupSummary = pending?.let { preview ->
                    val current = listening
                    val emptyWarning = preview.isEmpty &&
                        (current.playlists.isNotEmpty() || current.favourites.isNotEmpty() || current.recent.isNotEmpty())
                    buildString {
                        append("${preview.library.playlists.size} playlists, ${preview.library.favourites.size} favourites, ${preview.library.recent.size} recent tracks.")
                        append("\n\nThis replaces playlists, favourites, recent tracks, saved searches and settings. Accounts and scrobbling consent stay on this device.")
                        if (emptyWarning) {
                            append("\n\nWarning: this backup is empty and will clear your current library.")
                        }
                    }
                },
                onConfirmBackup = { pending?.let { model.confirmRestoreBackup(it, listening) } },
                onDismissBackup = model::dismissRestoreBackup,
                devices = org.aura.ui.DeviceActions(
                    session = model.remoteInfo.collectAsStateWithLifecycle().value,
                    suggestion = model.suggestion.collectAsStateWithLifecycle().value,
                    matches = model.suggestionMatches.collectAsStateWithLifecycle().value,
                    pending = transfer?.let { "${it.tracks.size} tracks · ${it.tracks[it.index].title} · ${it.elapsed / 1000}s" },
                    output = {
                        val shown = Build.VERSION.SDK_INT >= 34 && runCatching {
                            android.media.MediaRouter2.getInstance(this).showSystemOutputSwitcher()
                        }.getOrDefault(false)
                        if (!shown) runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                            .onFailure { model.message.value = "Output settings unavailable." }
                    },
                    cast = { runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) }
                        .onFailure { model.message.value = "Android Cast settings unavailable." } },
                    send = { queueExporter.launch("orphic-queue.json") },
                    receive = { queueImporter.launch(arrayOf("application/json", "text/plain")) },
                    accept = model::acceptQueue,
                    dismiss = { model.transfer.value = null },
                    remote = model::toggleRemote,
                    search = model::searchSuggestion,
                    respond = model::respond,
                ),
                exportDiagnostics = { logExporter.launch("orphic-diagnostics.txt") },
                importHistory = { historyImporter.launch(arrayOf("application/json", "text/csv", "text/*", "application/octet-stream")) },
                exportDiscoveryMetrics = { metricsExporter.launch("orphic-discovery-metrics.json") },
                clearLyricsCache = model::clearLyricsCache,
                shareText = { text ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    runCatching { startActivity(Intent.createChooser(intent, "Share lyric")) }
                },
                shareLyricCard = { track, line ->
                    model.shareLyricCard(this@MainActivity, track, line)
                },
                dynamicAccent = dynamicAccent,
                immersiveVideo = {
                    DisposableEffect(window) {
                        val bars = WindowCompat.getInsetsController(window, window.decorView)
                        val previous = bars.systemBarsBehavior
                        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        bars.hide(WindowInsetsCompat.Type.systemBars())
                        onDispose {
                            bars.show(WindowInsetsCompat.Type.systemBars())
                            bars.systemBarsBehavior = previous
                        }
                    }
                },
                videoStage = {
                    AndroidView(
                        factory = { ctx -> SurfaceView(ctx) },
                        update = { surface ->
                            surface.keepScreenOn = playback.playing && mergedPlayback.videoError == null
                            model.videoDeck.attach(surface)
                        },
                        onRelease = { model.videoDeck.detach(it) },
                    )
                },
                permissions = permissions,
                requestPermission = { key ->
                    if (key == PermissionKey.Notifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPrompt.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                authState = authState,
                startSignIn = {
                    signInLauncher.launch(Intent(this@MainActivity, AuthSignInActivity::class.java))
                },
                signOut = model::signOut,
                spotifyAuthState = spotifyAuthState,
                importState = importState,
                onImportLink = model::importFromLink,
                onLoadYouTubePlaylists = model::loadYouTubePlaylists,
                onLoadSpotifyPlaylists = model::loadSpotifyPlaylists,
                onImportRemotePlaylist = model::importRemotePlaylist,
                onStartSpotifyEmailLogin = model::startSpotifyEmailLogin,
                onSubmitSpotifyCode = model::submitSpotifyCode,
                onCancelSpotifyLogin = model::cancelSpotifyLogin,
                onDisconnectSpotify = model::disconnectSpotify,
                onResolveImportConflict = model::resolveImportConflict,
                onDismissImportConflict = model::dismissImportConflict,
                onClearImportError = model::clearImportError,
                onSyncPlaylist = model::syncPlaylist,
                monthStats = monthStats,
                allStats = allStats,
                onClearStats = model::clearStats,
                onRefreshStats = model::refreshStats,
                cacheSizeLabel = cacheSizeLabel,
                clearMediaCache = model::clearMediaCache,
                downloadsLabel = downloadsLabel,
                clearDownloads = model::clearDownloads,
                downloadStates = downloadStates,
                playlistDownloads = playlistDownloads,
                isTrackDownloaded = model::isTrackDownloaded,
                onDownloadTrack = model::downloadTrack,
                onDownloadPlaylist = model::downloadPlaylist,
                onDownloadCollection = model::downloadCollection,
                onCancelPlaylistDownload = model::cancelPlaylistDownload,
                offlineReadiness = offlineReadiness,
                onCheckOfflineReadiness = model::checkPlaylistOffline,
                onPlayOfflineAvailable = model::playPlaylistOffline,
                onDismissOfflineReadiness = model::closeOfflineReadiness,
                onRemoveDownload = model::removeDownload,
                onClearDownloadError = model::clearDownloadError,
                listenBrainzUser = lbUser,
                listenBrainzBusy = lbBusy,
                listenBrainzError = lbError,
                onConnectListenBrainz = model::connectListenBrainz,
                onDisconnectListenBrainz = model::disconnectListenBrainz,
                lastFmConnected = lastFmConnected,
                lastFmError = lastFmError,
                onConnectLastFm = model::connectLastFm,
                onDisconnectLastFm = model::disconnectLastFm,
                canHarmonicSort = canHarmonicSort,
                onHarmonicSortQueue = { model.harmonicSortQueue(playback) },
                updateLabel = updateLabel,
                installedVersion = model.version,
                onCheckUpdates = { model.checkUpdates() },
                contactUs = {
                    val email = RecommendationEngine.SUPPORT_EMAIL
                    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email")).apply {
                        putExtra(Intent.EXTRA_SUBJECT, "Orphic feedback (v${model.version})")
                    }
                    runCatching { startActivity(intent) }.onFailure {
                        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Orphic contact", email))
                        model.message.value = "Email copied: $email"
                    }
                },
                selectedMood = selectedMood,
                moodFeed = moodFeed,
                openMood = { mood -> model.openMood(mood, refresh = false) },
                refreshMood = { mood -> model.openMood(mood, refresh = true) },
                closeMood = model::closeMood,
                forYouSections = remember(sessionSection, savedSections, listening.pauseHistory) {
                    if (listening.pauseHistory) emptyList()
                    else SessionPicks.distinctRows(listOfNotNull(sessionSection) + savedSections)
                },
                forYouLoading = forYouLoading,
                forYouNotice = forYouNotice,
                recommendationQuality = recommendationQuality,
                openForYou = model::openForYou,
                refreshForYou = model::refreshForYou,
                onVisibleRecommendations = model::visibleRecommendations,
                onPlayRecommendation = model::playRecommendation,
                onPlaySearch = model::playSearchTrack,
                onNotForMe = model::notForMe,
                update = update,
                dismissUpdate = model::dismissUpdate,
                downloadUpdate = { release ->
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.url)))
                        model.dismissUpdate()
                    } catch (_: android.content.ActivityNotFoundException) {
                        model.message.value = "Install a browser to open the update."
                    }
                },
                lyricsTranslation = lyricsTranslation,
                lyricsTranslating = lyricsTranslating,
                onRetryLyricsTranslation = model::retryLyricsTranslation,
                defaultLyricsLanguage = defaultLyricsLanguage,
                translationOptions = translationOptions,
                chooseTranslation = model::chooseTranslation,
                showTranslation = model::showTranslation,
                sideB = sideB,
                sideBActions = sideBActions,
            )
            // One-shot launch intro honors explicit Off / OS animator scale == 0,
            // while still playing cleanly when Battery Saver is enabled.
            val introAnimate = ValueAnimator.areAnimatorsEnabled() && listening.motionMode != MotionMode.Off
            OrphicOpening(
                ready = profileReady,
                animate = introAnimate,
                freshLaunch = freshLaunch,
                windowReady = windowReady,
            )
        }
    }

    private var motionAllowed by mutableStateOf(false)
    private fun checkMotion() {
        motionAllowed = ValueAnimator.areAnimatorsEnabled() && !getSystemService(PowerManager::class.java).isPowerSaveMode
    }
    private val power = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = checkMotion()
    }
    private val motion = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = checkMotion()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleVoiceRequest(intent)
    }

    private fun handleVoiceRequest(request: Intent) {
        if (request.action != android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val query = request.getStringExtra(android.app.SearchManager.QUERY) ?: return
        if (query.length <= 256) model.playFromVoice(query.trim())
    }

    override fun onStart() {
        super.onStart()
        model.enterForeground()
        model.videoDeck.setForeground(true)
        registerReceiver(power, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, motion)
        checkMotion()
    }

    override fun onStop() {
        if (!isChangingConfigurations) model.leaveForeground()
        model.videoDeck.setForeground(false)
        unregisterReceiver(power)
        contentResolver.unregisterContentObserver(motion)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
        model.refreshPermissions()
    }
}

class MusicModel(app: Application) : AndroidViewModel(app), KoinComponent {
    private val local by inject<LocalAudio>()
    private val downloader by inject<OfflineDownloads>()
    private val catalogue by inject<Catalogue>()
    private val lyricsClient by inject<LyricsClient>()
    private val lyricsCache by inject<LyricsDiskCache>()
    private val lyricsTranslator by inject<LyricsTranslator>()
    private val youtube by inject<YouTubeProvider>()
    private val spotify by inject<SpotifyProvider>()
    private val homeCache by inject<HomeFeedCache>()
    private val historyStore by inject<HistoryStore>()
    private val discoveryMemory by inject<DiscoveryMemoryStore>()
    private val recommendationStore by inject<RecommendationTasteStore>()
    private val forYouCache by inject<ForYouCache>()
    private val authStore by inject<AuthStore>()
    private val ytLibrary by inject<YouTubeLibraryClient>()
    private val spotifyAuthStore by inject<SpotifyAuthStore>()
    private val spotifyConnect by inject<SpotifyConnectClient>()
    private val scrobbleAuthStore by inject<ScrobbleAuthStore>()
    private val listenBrainz by inject<ListenBrainzClient>()
    private val lastFmAuthStore by inject<LastFmAuthStore>()
    private val lastFm by inject<LastFmClient>()
    private val graphCache by inject<GraphCache>()
    private val banditStore by inject<BanditStore>()
    private val wikidataClient by inject<WikidataMbidClient>()
    private val lbLabsClient by inject<ListenBrainzLabsClient>()
    private val updateChecker by inject<UpdateChecker>()
    private val listenerStore by inject<ListenerProfileStore>()
    private val firebaseListeners by inject<FirebaseListeners>()
    val countAvailable get() = firebaseListeners.available
    private var countJob: Job? = null
    val listener = MutableStateFlow<ListenerProfile?>(null)
    val savingListener = MutableStateFlow(false)
    val listenerError = MutableStateFlow<String?>(null)
    private var foreground = false
    val sources = catalogue.providers.map { it.name }
    val engine = AndroidEngine(app, viewModelScope, catalogue.providers)
    internal val videoDeck = VideoDeck(
        context = app,
        scope = viewModelScope,
        httpClient = (app as AuraApp).streamHttpClient,
        youtube = youtube,
        spotify = spotify,
        diagnostics = { msg -> (app as AuraApp).recordDiagnostic(msg) },
        clock = engine::audioClock,
    )
    val discovery = Browser()
    val results = Browser()

    val permissions = MutableStateFlow(readPermissions(app))
    val authState = MutableStateFlow<AuthState>(AuthState.SignedOut)
    val spotifyAuthState = MutableStateFlow<SpotifyAuthState>(SpotifyAuthState.Disconnected)
    val importState = MutableStateFlow(ImportSheetState())
    val monthStats = MutableStateFlow(ListeningStats())
    val allStats = MutableStateFlow(ListeningStats())
    val cacheSizeLabel = MutableStateFlow("")
    val downloadsLabel = MutableStateFlow("")
    val downloadStates get() = downloader.states
    val playlistDownloads = MutableStateFlow<Map<String, PlaylistDownloadProgress>>(emptyMap())
    private val transfers = PendingDownloads(app.noBackupFilesDir.resolve("pending-downloads"))
    private val stoppingBatches = mutableSetOf<String>()
    private val playlistDownloadJobs = mutableMapOf<String, Job>()
    val offlineReadiness = MutableStateFlow(OfflineReadinessState())
    private var offlineScanJob: Job? = null
    val listenBrainzUser = MutableStateFlow<String?>(null)
    val listenBrainzBusy = MutableStateFlow(false)
    val listenBrainzError = MutableStateFlow<String?>(null)
    val lastFmConnected = MutableStateFlow(false)
    val lastFmError = MutableStateFlow<String?>(null)
    private var activeLastFmCreds: LastFmCredentials? = null
    val updateLabel = MutableStateFlow("Check for updates")
    val version = BuildConfig.VERSION_NAME
    val update = MutableStateFlow<UpdateStatus.Available?>(null)
    private var checking = false
    private var manualCheck = false
    private var activeScrobbleToken: String? = null
    val dynamicAccent = MutableStateFlow<Int?>(null)

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = getApplication<AuraApp>().mediaCacheBytes()
            val mb = bytes / (1024.0 * 1024.0)
            cacheSizeLabel.value = if (mb < 0.1) "0 MB" else String.format(java.util.Locale.US, "%.1f MB", mb)
        }
    }

    fun clearMediaCache() {
        if (PlaybackService.busy()) {
            message.value = "Pause playback before clearing cached audio."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cleared = getApplication<AuraApp>().clearMediaCache()
            refreshCacheSize()
            message.value = if (cleared) "Cleared cached audio." else "Some cached audio is still in use."
        }
    }

    fun refreshDownloadsLabel() {
        viewModelScope.launch(Dispatchers.IO) {
            downloadsLabel.value = downloader.storageSummary()
        }
    }

    fun isTrackDownloaded(track: Track): Boolean = downloader.isDownloaded(track)

    fun clearDownloadError(key: String) = downloader.clearFailed(key)

    private fun checkDownloadBudget(): Boolean {
        if (clearingDownloads) {
            message.value = "Wait for download cleanup to finish."
            return false
        }
        val reason = downloader.blockedReason() ?: return true
        message.value = reason
        return false
    }

    fun downloadTrack(track: Track) {
        if (!checkDownloadBudget()) return
        message.value = "Downloading “${track.title}”…"
        viewModelScope.launch {
            val result = downloader.download(track)
            result.onSuccess {
                refresh()
                refreshDownloadsLabel()
                message.value = "Saved “${track.title}” to On device."
            }.onFailure { err ->
                message.value = err.message ?: "Couldn’t download “${track.title}”."
            }
        }
    }

    fun checkPlaylistOffline(playlist: Playlist) {
        offlineScanJob?.cancel()
        offlineReadiness.value = OfflineReadinessState(open = true, playlist = playlist, scanning = true)
        offlineScanJob = viewModelScope.launch {
            val providers = catalogue.providers.associateBy { it.name }
            val report = withContext(Dispatchers.IO) {
                playlist.offlineReadiness(
                    providers = providers,
                    localReadable = { track -> track.provider == local.library.name && local.isReadable(track.id) },
                    isCompletedDownload = downloader::isDownloaded,
                    isIncompleteDownload = downloader::isIncomplete,
                    onCheck = { coroutineContext.ensureActive() },
                )
            }
            ensureActive()
            offlineReadiness.update { current ->
                if (!current.open || current.playlist?.name != playlist.name) current
                else current.copy(scanning = false, revalidating = false, report = report)
            }
        }
    }

    fun closeOfflineReadiness() {
        offlineScanJob?.cancel()
        offlineReadiness.value = OfflineReadinessState()
    }

    /** Revalidates offline files off the UI thread and plays only verified ready occurrences. */
    fun playPlaylistOffline(playlist: Playlist) {
        offlineScanJob?.cancel()
        offlineReadiness.update { it.copy(revalidating = true) }
        offlineScanJob = viewModelScope.launch {
            val providers = catalogue.providers.associateBy { it.name }
            val report = withContext(Dispatchers.IO) {
                playlist.offlineReadiness(
                    providers = providers,
                    localReadable = { track -> track.provider == local.library.name && local.isReadable(track.id) },
                    isCompletedDownload = downloader::isDownloaded,
                    isIncompleteDownload = downloader::isIncomplete,
                    onCheck = { coroutineContext.ensureActive() },
                )
            }
            ensureActive()
            if (report.readyTracks.isEmpty()) {
                offlineReadiness.update {
                    it.copy(scanning = false, revalidating = false, report = report)
                }
                message.value = "No tracks in “${playlist.name}” are available offline right now."
                return@launch
            }
            val offlineQueue = withContext(Dispatchers.IO) {
                report.readyTracks.map { track ->
                    val localArt = track.artwork?.takeIf {
                        it.startsWith("file://") || it.startsWith("content://")
                    } ?: downloader.existingArtworkUri(track)
                    track.copy(artwork = localArt)
                }
            }
            ensureActive()
            autoplayJob?.cancel()
            lyricJob?.cancel()
            relatedJob?.cancel()
            lyrics.value = null
            lyricsTranslation.value = null
            lyricsLoading.value = false
            related.value = emptyList()
            warmGraphJob?.cancel()
            closeOfflineReadiness()
            engine.playQueue(Playlist("${playlist.name} (Offline)", offlineQueue), offlineQueue.first(), 0, QueueMode.Offline)
        }
    }

    fun downloadPlaylist(playlist: Playlist) = downloadBatch(playlist.name, confirmed = playlist) { playlist }

    fun downloadCollection(collection: MusicCollection) {
        val provider = catalogue.providers.firstOrNull { it.name == collection.provider }
        if (provider == null || Capability.Download !in provider.capabilities) {
            message.value = "This provider only offers listings or streaming. Downloads aren’t available."
            return
        }
        downloadBatch(collection.title, saveList = true) {
            val tracks = PlaylistImportMerger.loadPages(provider, collection)
            Playlist(collection.title, tracks, source = collection.provider, sourceId = collection.id)
        }
    }

    fun cancelPlaylistDownload(name: String) {
        playlistDownloadJobs[name]?.let { stoppingBatches.add(name); it.cancel() }
    }

    // Keep one transfer per playlist and serialize batches so overlapping mixes reuse completed files.
    private val playlistTransfer = Mutex()
    private fun downloadBatch(
        title: String, saveList: Boolean = false, confirmed: Playlist? = null, load: suspend () -> Playlist,
    ) {
        if (!checkDownloadBudget()) return
        var key = title
        var index = 1
        while (playlistDownloadJobs.containsKey(key)) key = "$title (${++index})"
        // Stopping a restored batch must also remove its snapshot while it waits for a transfer slot.
        var snapshot: Playlist? = confirmed
        var finished = false
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            playlistDownloads.update { it + (key to PlaylistDownloadProgress(total = 0)) }
            try {
                playlistTransfer.withLock {
                    if (!checkDownloadBudget()) return@withLock
                    val playlist = withContext(Dispatchers.IO) { load() }
                    snapshot = playlist
                    if (playlist.tracks.isEmpty()) {
                        message.value = "No tracks were returned for “$key”."
                        return@withLock
                    }
                    val providers = catalogue.providers.associateBy { it.name }
                    val plan = withContext(Dispatchers.IO) {
                        playlist.downloadPlan(providers, localAvailable = { track ->
                            ensureActive()
                            track.provider == local.library.name && local.isReadable(track.id)
                        }, isOffline = { track ->
                            ensureActive()
                            downloader.isDownloaded(track)
                        })
                    }
                    if (saveList && (plan.candidates.isNotEmpty() || plan.alreadyOffline > 0)) {
                        change { saved ->
                            if (saved.playlists.any { it.tracks == playlist.tracks }) saved
                            else saved.saveQueueAsPlaylist(saved.uniquePlaylistName(playlist.name), playlist.tracks)
                        }
                    }
                    if (plan.candidates.isEmpty()) {
                        finished = true
                        message.value = when {
                            plan.unavailable == 0 && plan.alreadyOffline > 0 ->
                                "All tracks in “${playlist.name}” are already available offline."
                            plan.unavailable > 0 && plan.alreadyOffline > 0 ->
                                "Some tracks in “${playlist.name}” are already offline. Downloads aren’t available for the rest."
                            plan.unavailable > 0 ->
                                "No eligible downloads in “${playlist.name}”. Check file access and provider availability."
                            else -> "No tracks in “${playlist.name}” can be downloaded."
                        }
                        return@withLock
                    }
                    val reserved = withContext(Dispatchers.IO) {
                        transfers.remember(playlist)
                        downloader.reservedFiles(playlist)
                    }
                    val total = plan.candidates.size
                    playlistDownloads.update { it + (key to PlaylistDownloadProgress(total = total)) }
                    message.value = "Downloading $total track${if (total == 1) "" else "s"} from “${playlist.name}”…"
                    var completed = 0
                    var failed = 0
                    plan.candidates.forEach { track ->
                        ensureActive()
                        playlistDownloads.update {
                            it + (key to PlaylistDownloadProgress(
                                total = total,
                                completed = completed,
                                failed = failed,
                                currentTitle = track.title,
                            ))
                        }
                        if (!checkDownloadBudget()) return@withLock
                        val alreadySaved = withContext(Dispatchers.IO) { downloader.isDownloaded(track) }
                        if (alreadySaved) completed++ else {
                            val result = downloader.download(track, reserved)
                            if (result.isSuccess) completed++ else {
                                if (!checkDownloadBudget()) return@withLock
                                val reason = result.exceptionOrNull()?.message
                                if (reason?.contains("budget", ignoreCase = true) == true) {
                                    message.value = reason
                                    return@withLock
                                }
                                failed++
                            }
                        }
                    }
                    finished = true
                    refresh()
                    refreshDownloadsLabel()
                    message.value = buildString {
                        append("Downloaded $completed of $total track${if (total == 1) "" else "s"} from “${playlist.name}”.")
                        if (failed > 0) append(" $failed failed.")
                        if (plan.alreadyOffline > 0) append(" " + plan.alreadyOffline + " already offline.")
                        if (plan.unavailable > 0) append(" " + plan.unavailable + " unavailable.")
                    }
                }
            } catch (cancel: CancellationException) {
                message.value = "Stopped downloading “$key”. Completed tracks are still available."
                refresh()
                refreshDownloadsLabel()
                throw cancel
            } catch (failure: ProviderFailureException) {
                message.value = failure.message ?: "Couldn’t load the entire playlist. No files were changed."
            } catch (_: Exception) {
                message.value = "Couldn’t finish the playlist download. Already saved tracks are still available."
            } finally {
                val stopped = stoppingBatches.remove(key)
                if (finished || stopped) withContext(NonCancellable + Dispatchers.IO) {
                    snapshot?.let(transfers::finish)
                }
                playlistDownloadJobs.remove(key)
                playlistDownloads.update { it - key }
                if (playlistDownloadJobs.isEmpty() && resumeWhenIdle) {
                    resumeWhenIdle = false
                    resumeBatches()
                }
            }
        }
        playlistDownloadJobs[key] = job
        job.start()
    }

    private val transferNetwork = app.getSystemService(android.net.ConnectivityManager::class.java)
    private var watchingTransfers = false
    private val transferCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        private var usable: android.net.Network? = null
        override fun onLost(network: android.net.Network) {
            if (usable == network) usable = null
        }
        override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
            val canResume = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                (!applicationState.preferences.wifiOnlyDownloads ||
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            if (canResume && usable != network) viewModelScope.launch {
                if (foreground && profileReady.value) resumeBatches()
            }
            usable = network.takeIf { canResume }
        }
    }

    private fun stopWatchingTransfers() {
        if (watchingTransfers) runCatching { transferNetwork?.unregisterNetworkCallback(transferCallback) }
        watchingTransfers = false
    }

    private var resumeWhenIdle = false
    private var pendingScan: Job? = null
    private var clearingDownloads = false

    private fun resumeBatches() {
        if (!foreground || listening.value.offlineMode || clearingDownloads) return
        if (playlistDownloadJobs.isNotEmpty()) {
            resumeWhenIdle = true
            return
        }
        if (pendingScan?.isActive == true) return
        pendingScan = viewModelScope.launch {
            val pending = withContext(Dispatchers.IO) { transfers.pending() }
            if (!foreground || clearingDownloads || downloader.blockedReason() != null) return@launch
            if (playlistDownloadJobs.isEmpty()) pending.forEach(::downloadPlaylist) else resumeWhenIdle = true
        }
    }

    fun removeDownload(track: Track) {
        viewModelScope.launch {
            downloader.remove(track)
            refresh()
            refreshDownloadsLabel()
            message.value = "Removed offline download."
        }
    }

    fun clearDownloads() {
        if (clearingDownloads) return
        clearingDownloads = true
        resumeWhenIdle = false
        viewModelScope.launch {
            try {
                pendingScan?.cancelAndJoin()
                val batches = playlistDownloadJobs.values.toList()
                batches.forEach { it.cancel() }
                batches.joinAll()
                withContext(Dispatchers.IO) { transfers.clear() }
                val removed = downloader.clearAll()
                refresh()
                refreshDownloadsLabel()
                message.value = if (removed > 0) "Cleared $removed offline download(s)." else "No offline downloads to clear."
            } finally {
                clearingDownloads = false
            }
        }
    }

    fun connectListenBrainz(token: String) {
        listenBrainzBusy.value = true
        listenBrainzError.value = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { listenBrainz.validateToken(token) }
            listenBrainzBusy.value = false
            result.onSuccess { user ->
                val session = ScrobbleSession(user, token.trim())
                withContext(Dispatchers.IO) { scrobbleAuthStore.save(session) }
                activeScrobbleToken = session.token
                listenBrainzUser.value = session.username
                change { it.copy(listenBrainzEnabled = true) }
                message.value = "ListenBrainz connected as $user."
            }.onFailure { err ->
                listenBrainzError.value = err.message ?: "Couldn’t verify token."
            }
        }
    }

    fun disconnectListenBrainz() {
        viewModelScope.launch(Dispatchers.IO) { scrobbleAuthStore.clear() }
        activeScrobbleToken = null
        listenBrainzUser.value = null
        listenBrainzError.value = null
        change { it.copy(listenBrainzEnabled = false) }
        message.value = "Disconnected ListenBrainz."
    }

    private var lastFmConnection: Job? = null
    private val credentialLock = Mutex()

    fun connectLastFm(apiKey: String, apiSecret: String, sessionKey: String) {
        val creds = LastFmCredentials(apiKey.trim(), apiSecret.trim(), sessionKey.trim())
        if (!creds.isValid) {
            lastFmError.value = "Fill in API key, API secret, and session key."
            return
        }
        lastFmError.value = null
        lastFmConnection?.cancel()
        lastFmConnection = viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                credentialLock.withLock {
                    !listening.value.offlineMode && lastFm.validate(creds) &&
                        runCatching { lastFmAuthStore.save(creds) }.isSuccess
                }
            }
            if (!ok) {
                lastFmError.value = "Couldn’t verify Last.fm. Check your connection and session credentials."
                message.value = lastFmError.value
                return@launch
            }
            activeLastFmCreds = creds
            lastFmConnected.value = true
            change { it.copy(lastFmEnabled = true) }
            message.value = "Last.fm scrobbling enabled."
        }
    }

    fun disconnectLastFm() {
        lastFmConnection?.cancel()
        viewModelScope.launch(Dispatchers.IO) { credentialLock.withLock { lastFmAuthStore.clear() } }
        activeLastFmCreds = null
        lastFmConnected.value = false
        lastFmError.value = null
        change { it.copy(lastFmEnabled = false) }
        message.value = "Disconnected Last.fm."
    }

    fun canHarmonicSortQueue(state: Playback): Boolean =
        HarmonicQueue.countMeasuredUpcoming(state.queue, applicationState.acoustics.cachedMap(), state.index) >= 2

    fun harmonicSortQueue(state: Playback) {
        viewModelScope.launch {
            val desired = withContext(Dispatchers.Default) {
                HarmonicQueue.order(state.queue, applicationState.acoustics.cachedMap(), state.index)
            }
            message.value = when {
                desired == state.queue -> "Upcoming songs are already in order."
                engine.replaceUpcoming(state, desired) -> "Upcoming queue sorted by key and tempo."
                else -> "Queue changed or shuffle is on. Check the queue and retry."
            }
        }
    }

    fun dismissUpdate() {
        // Dismiss for this visit only so users are prompted again on the next app open.
        update.value = null
    }

    val transfer = MutableStateFlow<QueueHandoff?>(null)
    val remoteInfo = MutableStateFlow<String?>(null)
    val suggestion = MutableStateFlow<String?>(null)
    val suggestionMatches = MutableStateFlow<List<Track>?>(null)
    private var remote: ListeningRemote? = null
    private var remoteJob: Job? = null
    private var suggestionJob: Job? = null

    fun sendQueue(uri: Uri) {
        val state = engine.state.value
        viewModelScope.launch(Dispatchers.IO) {
            message.value = runCatching {
                val data = QueueHandoff.snapshot(state)
                val json = data.encode()
                checkNotNull(applicationState.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
                "Exported ${data.tracks.size} songs. Skipped ${state.queue.size - data.tracks.size} local or unavailable songs."
            }.getOrElse { "Couldn’t export. Select a catalogue song and check file access." }
        }
    }

    fun receiveQueue(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val text = checkNotNull(applicationState.contentResolver.openInputStream(uri)).use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val part = ByteArray(8192)
                    while (true) {
                        val n = input.read(part)
                        if (n < 0) break
                        require(n > 0 && out.size() + n <= QueueHandoff.MAX_BYTES)
                        out.write(part, 0, n)
                    }
                    out.toByteArray().decodeToString(throwOnInvalidSequence = true)
                }
                transfer.value = QueueHandoff.decode(text)
            }.onFailure { message.value = "Invalid or unreadable Orphic queue. Playback unchanged." }
        }
    }

    fun acceptQueue() {
        val data = transfer.value ?: return
        transfer.value = null
        viewModelScope.launch {
            val offline = listening.value.offlineMode
            val generation = engine.state.value.queueGeneration
            if (offline && !withContext(Dispatchers.IO) { data.tracks.all(::readableOffline) }) {
                message.value = "Some songs need a connection. Playback unchanged."
                return@launch
            }
            if (listening.value.offlineMode != offline || generation != engine.state.value.queueGeneration) {
                message.value = "Playback changed. Import the queue again to replace it."
                return@launch
            }
            engine.playQueue(Playlist("Transferred queue", data.tracks), data.tracks[data.index], data.index,
                if (offline) QueueMode.Offline else QueueMode.Standard, data.elapsed)
        }
    }

    fun toggleRemote() {
        if (remote != null) return stopRemote()
        if (listening.value.offlineMode) {
            message.value = "Turn off offline mode to host a remote."
            return
        }
        if (!foreground) return
        val session = runCatching { ListeningRemote(applicationState) }.getOrElse {
            message.value = "Wi-Fi controls aren’t available on this device."
            return
        }
        remote = session
        remoteJob = viewModelScope.launch {
            try {
                val pairing = withContext(Dispatchers.IO) { session.open() }
                if (remote !== session || !foreground || listening.value.offlineMode) return@launch
                remoteInfo.value = pairing
                withContext(Dispatchers.IO) {
                    session.serve { command ->
                        viewModelScope.launch control@{
                            if (session !== remote || !foreground || listening.value.offlineMode) return@control
                            when (command) {
                                "toggle" -> engine.toggle()
                                "next" -> engine.next()
                                "previous" -> engine.previous()
                                else -> if (suggestion.value == null) suggestion.value = command.removePrefix("suggest ")
                            }
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (session === remote) message.value = "Connect to private Wi-Fi and try again."
            } finally {
                if (session === remote) stopRemote() else runCatching { session.close() }
            }
        }
    }

    fun searchSuggestion() {
        val query = suggestion.value ?: return
        if (suggestionJob?.isActive == true || listening.value.offlineMode) return
        suggestionJob = viewModelScope.launch {
            val rows = withContext(Dispatchers.IO) {
                runCatching { catalogue.load(query).tracks }.getOrDefault(emptyList())
            }
            if (suggestion.value == query) suggestionMatches.value = rows.filter {
                it.availability == Availability.Stream && it.hasPlaybackSource() && !listening.value.isHidden(it)
            }.take(5)
        }
    }

    fun respond(track: Track?) {
        if (track != null && remote != null && foreground && !listening.value.offlineMode &&
            suggestionMatches.value?.contains(track) == true) {
            if (engine.state.value.queueMode == QueueMode.Offline) message.value = "End the offline queue to add online requests."
            else engine.append(track)
        }
        suggestionJob?.cancel()
        suggestion.value = null
        suggestionMatches.value = null
    }

    private fun stopRemote() {
        val previous = remote
        remote = null
        runCatching { previous?.close() }
        remoteJob?.cancel()
        remoteInfo.value = null
        respond(null)
    }

    fun enterForeground() {
        if (foreground) return
        foreground = true
        if (!watchingTransfers && transferNetwork != null) watchingTransfers = runCatching {
            transferNetwork.registerDefaultNetworkCallback(transferCallback)
        }.isSuccess
        translationForeground.value = true
        if (sessionSeed != null) updateSession()
        if (profileReady.value) {
            countVisit()
            checkUpdates(automatic = true)
            resumeBatches()
            if (RecommendationEngine.needsTasteRefresh(picksRefreshedAtMs, System.currentTimeMillis(), completedSincePicksRefresh)) {
                refreshPicks()
            }
        }
    }

    fun leaveForeground() {
        stopRemote()
        foreground = false
        stopWatchingTransfers()
        translationForeground.value = false
        sessionJob?.cancel()
    }

    fun saveListener(name: String, nickname: String?, countEnabled: Boolean, shareProfile: Boolean) {
        val current = listener.value
        val needsName = current == null || current.name.equals("Listener", ignoreCase = true)
        val cleanName = name.trim()
        if (!needsName || savingListener.value || !ListenerProfile.validName(cleanName) || cleanName.equals("Listener", ignoreCase = true)) return
        val cleanNick = nickname?.filterNot(Char::isISOControl)?.trim()?.take(ListenerProfile.MAX_LENGTH)?.ifEmpty { null }
        persistListener(ListenerProfile(cleanName, nickname = cleanNick,
            countEnabled = countEnabled && countAvailable, shareProfile = shareProfile))
    }

    fun setListenerCount(enabled: Boolean, shareProfile: Boolean) {
        val profile = listener.value ?: return
        val updated = profile.copy(sync = false, countEnabled = enabled, shareProfile = shareProfile)
        if (!countAvailable || savingListener.value || profile == updated) return
        countJob?.cancel()
        countJob = null
        persistListener(updated)
    }

    private fun persistListener(profile: ListenerProfile) {
        savingListener.value = true
        listenerError.value = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { listenerStore.save(profile) }
                listener.value = profile
                countVisit()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                val error = "Couldn’t save your listener preferences. Please try again."
                if (listener.value == null) listenerError.value = error else message.value = error
            } finally {
                savingListener.value = false
            }
        }
    }

    private fun countVisit() {
        val profile = listener.value ?: return
        if (listening.value.offlineMode || !foreground || !profile.countEnabled || !countAvailable || countJob?.isActive == true) return
        countJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                withTimeoutOrNull(30_000) { firebaseListeners.opened(profile, version) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                // Anonymous sign-in may be offline. Try again on the next foreground visit.
                android.util.Log.w("Orphic", "Listener count deferred: ${e.javaClass.simpleName}")
            }
        }
    }

    fun checkUpdates(automatic: Boolean = false) {
        if (automatic && (!profileReady.value || listening.value.offlineMode)) return
        if (!automatic) manualCheck = true
        if (checking) return
        checking = true
        updateLabel.value = "Checking…"
        viewModelScope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) { updateChecker.check(version) }) {
                    is UpdateStatus.Available -> {
                        updateLabel.value = "View update · ${result.version}"
                        update.value = result
                    }
                    is UpdateStatus.UpToDate -> updateLabel.value = "Up to date ($version)"
                    is UpdateStatus.Unavailable -> {
                        updateLabel.value = "Check for updates"
                        if (manualCheck) message.value = result.message
                    }
                }
            } finally {
                checking = false
                manualCheck = false
            }
        }
    }

    private val artworkTheme by lazy { ArtworkTheme((getApplication<AuraApp>()).streamHttpClient) }

    fun updateArtworkAccent(url: String?) {
        if (url.isNullOrBlank()) {
            dynamicAccent.value = null
            return
        }
        viewModelScope.launch {
            dynamicAccent.value = artworkTheme.accentFor(url)
        }
    }

    fun shareLyricCard(context: Context, track: Track, line: String) {
        viewModelScope.launch {
            val accent = artworkTheme.accentFor(track.artwork) ?: dynamicAccent.value
            runCatching {
                LyricCardExporter.share(
                    context = context,
                    client = getApplication<AuraApp>().streamHttpClient,
                    track = track,
                    lyricLine = line,
                    accentArgb = accent,
                    artworkLoader = getApplication<AuraApp>().artworkLoader,
                )
            }.onFailure {
                message.value = "Could not create lyric card. Shared text instead."
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "“$line”\n— ${track.title} · ${track.artist.name} (Orphic)")
                }
                runCatching { context.startActivity(Intent.createChooser(intent, "Share lyric")) }
            }
        }
    }
    private var spotifyLoginJob: Job? = null
    private var pendingSpotifyCode: CompletableDeferred<String>? = null

    fun refreshStats() {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            monthStats.value = historyStore.stats(now - HistoryStore.THIRTY_DAYS_MS, now)
            allStats.value = historyStore.stats(0L, now)
            recommendationQuality.value = recommendationStore.load().quality
        }
    }

    fun clearStats() {
        rotationGeneration++
        invalidateTaste()
        forYouJob?.cancel()
        picksJob?.cancel()
        picks.value = Feed()
        homeArms = emptyMap()
        pickReasons.value = emptyList()
        forYouSections.value = emptyList()
        recommendationContexts.clear()
        autoplayJob?.cancel()
        autoplay.reset()
        skippedThisSession.clear()
        lastTasteSnapshot = null
        pendingPlay = null
        updateSession(null)
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.clear()
            discoveryMemory.clear()
            forYouCache.clear()
            recWrites.withLock {
                recommendationQuality.value = recommendationStore.clear().quality
                banditStore.clear()
                banditState = BanditState()
            }
            monthStats.value = ListeningStats()
            allStats.value = ListeningStats()
            dailyMixes.value = emptyList()
            message.value = "Cleared listening stats."
        }
    }

    fun refreshPermissions() {
        permissions.value = readPermissions(getApplication())
    }

    fun reloadAuth() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { authStore.load() }
            authState.value = loaded?.let { AuthState.SignedIn(it.profile) } ?: AuthState.SignedOut
            val sp = withContext(Dispatchers.IO) { spotifyAuthStore.load() }
            spotifyAuthState.value = sp?.let { SpotifyAuthState.Connected(it.profile) } ?: SpotifyAuthState.Disconnected
        }
    }

    fun signOut() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { authStore.clear() }
            runCatching { AuthSignInActivity.clearSignInCookies() }
            authState.value = AuthState.SignedOut
            importState.value = importState.value.copy(youtubePlaylists = emptyList())
            message.value = "Signed out and cleared local session."
        }
    }

    fun startSpotifyEmailLogin(email: String) {
        val clean = email.trim()
        if (!clean.contains('@') || !clean.contains('.')) {
            spotifyAuthState.value = SpotifyAuthState.Failed("Enter a valid email address.")
            return
        }
        spotifyLoginJob?.cancel()
        pendingSpotifyCode?.cancel()
        pendingSpotifyCode = null
        spotifyAuthState.value = SpotifyAuthState.SendingCode
        spotifyLoginJob = viewModelScope.launch {
            try {
                val session = withContext(Dispatchers.IO) {
                    spotifyConnect.signInWithEmail(clean) { codeLength ->
                        val deferred = CompletableDeferred<String>()
                        pendingSpotifyCode = deferred
                        spotifyAuthState.value = SpotifyAuthState.AwaitingCode(clean, codeLength)
                        val code = deferred.await()
                        spotifyAuthState.value = SpotifyAuthState.VerifyingCode
                        code
                    }
                }
                withContext(Dispatchers.IO) { spotifyAuthStore.save(session) }
                spotifyAuthState.value = SpotifyAuthState.Connected(session.profile)
                message.value = "Spotify account connected."
                loadSpotifyPlaylists()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                spotifyAuthState.value = SpotifyAuthState.Failed(
                    (error as? ProviderFailureException)?.message ?: "Couldn’t sign in to Spotify."
                )
            } finally {
                pendingSpotifyCode = null
            }
        }
    }

    fun submitSpotifyCode(code: String) {
        pendingSpotifyCode?.complete(code.trim())
    }

    fun cancelSpotifyLogin() {
        pendingSpotifyCode?.cancel()
        pendingSpotifyCode = null
        spotifyLoginJob?.cancel()
        spotifyLoginJob = null
        spotifyAuthState.value = SpotifyAuthState.Disconnected
    }

    fun disconnectSpotify() {
        cancelSpotifyLogin()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { spotifyAuthStore.clear() }
            spotifyAuthState.value = SpotifyAuthState.Disconnected
            importState.value = importState.value.copy(spotifyPlaylists = emptyList())
            message.value = "Disconnected Spotify account."
        }
    }

    fun clearImportError() {
        importState.value = importState.value.copy(error = null, status = null)
    }

    fun dismissImportConflict() {
        importState.value = importState.value.copy(pendingConflict = null)
    }

    fun resolveImportConflict(mode: PlaylistMergeMode) {
        val pending = importState.value.pendingConflict ?: return
        importState.value = importState.value.copy(pendingConflict = null)
        commitImportedPlaylist(pending.title, pending.incoming, mode, pending.source, pending.sourceId, pending.expected)
    }

    private fun handleImportedTracks(title: String, tracks: List<Track>, source: String? = null, sourceId: String? = null) {
        if (tracks.isEmpty()) {
            importState.value = importState.value.copy(busy = false, error = "No importable tracks were found.")
            return
        }
        val cleanName = PlaylistImportMerger.cleanTitle(title)
        val existing = listening.value.playlists.find { it.name.equals(cleanName, ignoreCase = true) }
        if (existing != null) {
            importState.value = importState.value.copy(
                busy = false,
                error = null,
                pendingConflict = PendingImportConflict(cleanName, tracks.size, tracks, source, sourceId, existing),
            )
        } else {
            importState.value = importState.value.copy(busy = false, error = null)
            commitImportedPlaylist(cleanName, tracks, PlaylistMergeMode.Merge, source, sourceId)
        }
    }

    private fun commitImportedPlaylist(
        title: String,
        tracks: List<Track>,
        mode: PlaylistMergeMode,
        source: String? = null,
        sourceId: String? = null,
        expected: Playlist? = null,
    ) {
        var resultName = PlaylistImportMerger.cleanTitle(title)
        var resultCount = tracks.size
        change(
            edit = { current ->
                val target = current.playlists.find { it.name == title }
                    ?: current.playlists.find { it.name.equals(title, true) }
                if (mode != PlaylistMergeMode.Copy && target != expected) throw StaleLibrary()
                val (next, saved) = PlaylistImportMerger.apply(current, title, tracks, mode, source, sourceId)
                resultName = saved.name
                resultCount = saved.tracks.size
                next
            },
            onSaved = {
                val status = "Imported “$resultName” ($resultCount tracks)."
                message.value = status
                importState.value = importState.value.copy(status = status, error = null)
            },
        )
    }

    /** Pulls newly added tracks for any imported playlist using its saved source reference. */
    fun syncPlaylist(playlist: Playlist) {
        val src = playlist.source ?: return
        val srcId = playlist.sourceId ?: return
        message.value = "Syncing “${playlist.name}”…"
        viewModelScope.launch {
            try {
                val tracks = when (src) {
                    "YouTubeMusic" -> {
                        val session = withContext(Dispatchers.IO) { authStore.load() }
                            ?: error("Sign in to YouTube Music to sync.")
                        withContext(Dispatchers.IO) { ytLibrary.fetchPlaylistTracks(session, srcId) }
                    }
                    "SpotifyAccount" -> {
                        val session = withContext(Dispatchers.IO) { spotifyAuthStore.load() }
                            ?: error("Sign in to Spotify to sync.")
                        val (fresh, loaded) = withContext(Dispatchers.IO) { spotifyConnect.fetchPlaylistTracks(session, srcId) }
                        if (fresh != session) withContext(Dispatchers.IO) { spotifyAuthStore.save(fresh) }
                        loaded
                    }
                    "SpotifyLink" -> withContext(Dispatchers.IO) {
                        val collection = MusicCollection(srcId, spotify.name, CollectionKind.Playlist, playlist.name, url = srcId)
                        val loaded = PlaylistImportMerger.loadPages(spotify, collection)
                        loaded
                    }
                    "YouTubeLink" -> withContext(Dispatchers.IO) {
                        val collection = MusicCollection(srcId, youtube.name, CollectionKind.Playlist, playlist.name, url = srcId)
                        val loaded = PlaylistImportMerger.loadPages(youtube, collection)
                        loaded
                    }
                    else -> emptyList()
                }
                if (tracks.isEmpty()) {
                    message.value = "No tracks returned while syncing “${playlist.name}”."
                    return@launch
                }
                commitImportedPlaylist(playlist.name, tracks, PlaylistMergeMode.Merge, src, srcId, playlist)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                message.value = (error as? ProviderFailureException)?.message ?: "Couldn’t sync “${playlist.name}”."
            }
        }
    }

    fun loadYouTubePlaylists() {
        if (importState.value.youtubeLoading) return
        importState.value = importState.value.copy(youtubeLoading = true, error = null)
        viewModelScope.launch {
            try {
                val session = withContext(Dispatchers.IO) { authStore.load() }
                if (session == null) {
                    authState.value = AuthState.SignedOut
                    importState.value = importState.value.copy(youtubeLoading = false, error = "Please sign in to YouTube Music first.")
                    return@launch
                }
                val list = withContext(Dispatchers.IO) { ytLibrary.listPlaylists(session) }
                importState.value = importState.value.copy(youtubeLoading = false, youtubePlaylists = list)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val failure = (error as? ProviderFailureException)?.failure
                importState.value = importState.value.copy(
                    youtubeLoading = false,
                    error = if (failure == StreamFailure.SignIn) "YouTube Music session expired. Please sign in again."
                    else "Couldn’t load YouTube Music playlists.",
                )
            }
        }
    }

    fun loadSpotifyPlaylists() {
        if (importState.value.spotifyLoading) return
        importState.value = importState.value.copy(spotifyLoading = true, error = null)
        viewModelScope.launch {
            try {
                val session = withContext(Dispatchers.IO) { spotifyAuthStore.load() }
                if (session == null) {
                    spotifyAuthState.value = SpotifyAuthState.Disconnected
                    importState.value = importState.value.copy(spotifyLoading = false)
                    return@launch
                }
                val (fresh, list) = withContext(Dispatchers.IO) { spotifyConnect.listPlaylists(session) }
                if (fresh != session) withContext(Dispatchers.IO) { spotifyAuthStore.save(fresh) }
                importState.value = importState.value.copy(spotifyLoading = false, spotifyPlaylists = list)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val failure = (error as? ProviderFailureException)?.failure
                importState.value = importState.value.copy(
                    spotifyLoading = false,
                    error = if (failure == StreamFailure.SignIn) "Spotify session expired. Please reconnect."
                    else "Couldn’t load Spotify playlists.",
                )
            }
        }
    }

    fun importRemotePlaylist(summary: RemotePlaylistSummary) {
        if (importState.value.busy) return
        importState.value = importState.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val tracks = when (summary.source) {
                    RemotePlaylistSource.YouTubeMusic -> {
                        val session = withContext(Dispatchers.IO) { authStore.load() }
                            ?: error("Not signed in")
                        withContext(Dispatchers.IO) { ytLibrary.fetchPlaylistTracks(session, summary.id) }
                    }
                    RemotePlaylistSource.Spotify -> {
                        val session = withContext(Dispatchers.IO) { spotifyAuthStore.load() }
                            ?: error("Not connected")
                        val (fresh, loaded) = withContext(Dispatchers.IO) { spotifyConnect.fetchPlaylistTracks(session, summary.id) }
                        if (fresh != session) withContext(Dispatchers.IO) { spotifyAuthStore.save(fresh) }
                        loaded
                    }
                }
                val sourceKey = if (summary.source == RemotePlaylistSource.YouTubeMusic) "YouTubeMusic" else "SpotifyAccount"
                handleImportedTracks(summary.title, tracks, sourceKey, summary.id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                importState.value = importState.value.copy(
                    busy = false,
                    error = (error as? ProviderFailureException)?.message ?: "Couldn’t import “${summary.title}”.",
                )
            }
        }
    }

    fun importFromLink(rawLink: String) {
        val parsed = PlaylistLinkParser.parse(rawLink)
        if (parsed == null) {
            importState.value = importState.value.copy(error = "Enter a valid Spotify or YouTube Music playlist URL.")
            return
        }
        if (importState.value.busy) return
        importState.value = importState.value.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val (title, tracks) = withContext(Dispatchers.IO) {
                    when (parsed.source) {
                        RemotePlaylistSource.Spotify -> {
                            val collection = MusicCollection(
                                id = parsed.canonicalUrl,
                                provider = spotify.name,
                                kind = parsed.kind,
                                title = "Spotify import",
                                url = parsed.canonicalUrl,
                            )
                            val loaded = PlaylistImportMerger.loadPages(spotify, collection)
                            val title = if (parsed.kind == CollectionKind.Album) {
                                loaded.firstOrNull()?.album?.title ?: "Spotify album"
                            } else {
                                spotify.playlistTitle(parsed.canonicalUrl) ?: "Spotify playlist"
                            }
                            title to loaded
                        }
                        RemotePlaylistSource.YouTubeMusic -> {
                            val collection = MusicCollection(
                                id = parsed.id,
                                provider = youtube.name,
                                kind = CollectionKind.Playlist,
                                title = "YouTube playlist",
                                url = parsed.canonicalUrl,
                            )
                            val loaded = PlaylistImportMerger.loadPages(youtube, collection)
                            "YouTube playlist" to loaded
                        }
                    }
                }
                val srcKey = when {
                    parsed.source == RemotePlaylistSource.Spotify && parsed.kind == CollectionKind.Playlist -> "SpotifyLink"
                    parsed.source == RemotePlaylistSource.YouTubeMusic -> "YouTubeLink"
                    else -> null
                }
                handleImportedTracks(title, tracks, srcKey, srcKey?.let { parsed.canonicalUrl })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                importState.value = importState.value.copy(
                    busy = false,
                    error = (error as? ProviderFailureException)?.message ?: "Couldn’t read that playlist link.",
                )
            }
        }
    }

    private fun readPermissions(context: Context): List<PermissionEntry> {
        val notificationState = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            PermissionState.System
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            PermissionState.Granted
        } else {
            PermissionState.NeedsPrompt
        }
        return listOf(
            PermissionEntry(
                key = PermissionKey.Notifications,
                title = "Playback notifications",
                summary = "Show lock-screen and shade controls while audio plays.",
                state = notificationState,
            ),
            PermissionEntry(
                key = PermissionKey.LocalFiles,
                title = "Local audio files",
                summary = "Granted per file using Android’s picker. Orphic never scans all storage.",
                state = PermissionState.System,
            ),
            PermissionEntry(
                key = PermissionKey.BackgroundPlayback,
                title = "Background playback",
                summary = "Keep music playing when you lock your screen or switch apps.",
                state = PermissionState.System,
            ),
            PermissionEntry(
                key = PermissionKey.Network,
                title = "Internet access",
                summary = "Load catalogue metadata, synced lyrics and online streams.",
                state = PermissionState.System,
            ),
        )
    }

    // The primary catalogue starts in discovery until the first explicit search.
    val feed get() = if (results.started) results.feed else discovery.feed
    private fun loadHome(saved: Listening) {
        if (saved.offlineMode) discovery.localSearch("") else discovery.search("")
    }

    private fun readableOffline(track: Track): Boolean =
        if (track.provider == local.library.name) local.isReadable(track.id) else downloader.isDownloaded(track)

    fun search(query: String) {
        if (listening.value.offlineMode) results.localSearch(query) else results.search(query)
    }
    val library = MutableStateFlow(Page(emptyList()))
    val message = MutableStateFlow<String?>(null)
    val pendingBackup = MutableStateFlow<BackupPreview?>(null)
    val lyrics = MutableStateFlow<Lyrics?>(null)
    val lyricsLoading = MutableStateFlow(false)
    val lyricsTranslation = MutableStateFlow<LyricsTranslationResult?>(null)
    val lyricsTranslating = MutableStateFlow(false)
    private val lyricsTranslationAttempt = MutableStateFlow(0)
    @Volatile private var forcedTranslationRetry = false
    private val translationForeground = MutableStateFlow(false)
    private val translationVisible = MutableStateFlow(false)
    // Consent is local to this installation. A restored language alone never enables uploads.
    private val translationPrefs = app.getSharedPreferences("translation_consent", Context.MODE_PRIVATE)
    private val translationCipher by inject<KeystoreCipher>()
    val translationOptions = MutableStateFlow(TranslationOptions(
        provider = TranslationProvider.entries.firstOrNull { it.name == translationPrefs.getString("provider", null) }
            ?: TranslationProvider.Google,
        source = translationPrefs.getString("source", null) ?: "auto",
        hasKey = translationPrefs.contains("sealedDeepL"),
    ))
    private val allowedTarget = MutableStateFlow(translationPrefs.getString("language", null))

    private fun deepLKey(): String? = translationPrefs.getString("sealedDeepL", null)?.let { encoded ->
        runCatching {
            translationCipher.decrypt(android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP)).decodeToString()
        }.getOrNull()
    }

    fun showTranslation(visible: Boolean) { translationVisible.value = visible }

    fun chooseTranslation(language: String?, options: TranslationOptions, newKey: String) {
        allowedTarget.value = null
        lyricsTranslation.value = null
        change(edit = { it.copy(lyricsTranslationLanguage = language) }, onSaved = {
            val next = if (language == null) TranslationOptions() else options
            val prefs = translationPrefs.edit().putString("language", language)
                .putString("provider", next.provider.name).putString("source", next.source)
            if (next.provider != TranslationProvider.DeepL) prefs.remove("sealedDeepL")
            else if (newKey.isNotBlank()) {
                val encrypted = runCatching {
                    android.util.Base64.encodeToString(translationCipher.encrypt(newKey.trim().encodeToByteArray()), android.util.Base64.NO_WRAP)
                }.getOrNull()
                if (encrypted == null) {
                    message.value = "Couldn’t store the DeepL key securely. Translation paused."
                    return@change
                }
                prefs.putString("sealedDeepL", encrypted)
            }
            prefs.apply()
            translationOptions.value = next.copy(hasKey = translationPrefs.contains("sealedDeepL"))
            allowedTarget.value = language
            lyricsTranslationAttempt.value++
        })
    }
    val related = MutableStateFlow<List<Track>>(emptyList())
    private var loading: Job? = null
    private var lyricJob: Job? = null
    private var relatedJob: Job? = null

    private val store = ListeningStore(app.filesDir.resolve("listening.json"))
    private val writes = Mutex()
    val listening = MutableStateFlow(Listening())
    val profileReady = MutableStateFlow(false)
    val picks = MutableStateFlow(Feed())
    val pickReasons = MutableStateFlow<List<RankedRecommendation>>(emptyList())
    val dailyMixes = MutableStateFlow<List<DailyMix>>(emptyList())
    @Volatile private var banditState = BanditState()
    private var homeArms: Map<String, BanditArm> = emptyMap()
    private var picksJob: Job? = null
    private var warmGraphJob: Job? = null
    private var autoplayJob: Job? = null
    private val autoplay = AutoplayCoordinator()
    private var picksRefreshedAtMs = 0L
    private var completedSincePicksRefresh = 0
    val forYouSections = MutableStateFlow<List<RecommendationSection>>(emptyList())
    val forYouLoading = MutableStateFlow(false)
    val forYouNotice = MutableStateFlow<String?>(null)
    val recommendationQuality = MutableStateFlow(RecommendationQuality())
    val sessionSection = MutableStateFlow<RecommendationSection?>(null)
    val sideB = MutableStateFlow(SideBState())
    private var sideBPlanJob: Job? = null
    private var sideBRefreshJob: Job? = null
    private var sideBSearchJob: Job? = null
    private var sideBCandidates: List<Track> = emptyList()
    private var sideBSnapshot: TasteSnapshot? = null
    private var sideBNowMs: Long = 0L
    private var sideBArtistGenres: Map<String, Set<String>> = emptyMap()
    private var sideBGraphEdges: Map<String, Set<String>> = emptyMap()
    private var sideBSimilarEdges: Map<String, Set<String>> = emptyMap()
    private var pendingPlay: PlayRecord? = null
    private var sessionJob: Job? = null
    private var sessionSeed: Track? = null
    private val skippedThisSession = linkedSetOf<String>()
    private var tasteRevision = 0L
    private var forYouJob: Job? = null
    private var forYouBuiltDay = -1L
    private var forYouAdventure: AdventureLevel? = null
    private var forYouRefreshedAtMs = 0L
    private var lastTasteSnapshot: TasteSnapshot? = null
    private val recWrites = Mutex()
    private var rotationGeneration = 0L
    private val forYouFreshMs = 60L * 60L * 1000L
    private val recommendationContexts = object : LinkedHashMap<String, RecommendationPlayContext>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RecommendationPlayContext>?): Boolean = size > 64
    }

    private val recommendationContextTtlMs = 6L * 60L * 60L * 1000L

    private class RecommendationPlayContext(
        val sectionId: String,
        val features: DoubleArray,
        val atMs: Long,
        val previousKey: String?,
        val arm: BanditArm? = null,
        var started: Boolean = false,
        var state: RecommendationPlayState = RecommendationPlayState(),
    )

    private fun registerRecommendationContext(key: String, context: RecommendationPlayContext) {
        val now = System.currentTimeMillis()
        val stale = recommendationContexts.filterValues { now - it.atMs > recommendationContextTtlMs }.keys.toList()
        for (staleKey in stale) recommendationContexts.remove(staleKey)
        recommendationContexts[key] = context
    }

    private fun activeRecommendationContext(key: String): RecommendationPlayContext? {
        val context = recommendationContexts[key] ?: return null
        if (System.currentTimeMillis() - context.atMs > recommendationContextTtlMs) {
            recommendationContexts.remove(key)
            return null
        }
        return context
    }

    /** Any track change closes open recommended plays, even when no skip event was emitted. */
    private fun closeOpenRecommendationPlays(playingKey: String?) {
        val iterator = recommendationContexts.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key == playingKey || !entry.value.started) continue
            if (entry.value.state.stage == RecommendationPlayStage.Active) {
                entry.value.state = RecommendationOutcomeTracker.close(entry.value.state)
                iterator.remove()
            }
        }
    }

    private fun currentHour(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)

    private fun recTrackKey(track: Track): String = "${track.provider}:${track.id}"

    private fun tasteSnapshotFor(
        listeningNow: Listening,
        events: List<PlayRecord>,
        nowMs: Long,
        hour: Int,
        artistGenres: Map<String, Set<String>> = emptyMap(),
    ): TasteSnapshot = TasteEngine.snapshot(listeningNow, events, nowMs, hour, artistGenres = artistGenres)

    fun visibleRecommendations(tracks: List<Track>) {
        if (foreground) rememberRotation(tracks, queued = false)
    }

    private fun rememberRotation(tracks: List<Track>, queued: Boolean) {
        if (tracks.isEmpty() || listening.value.pauseHistory) return
        val generation = rotationGeneration
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            recWrites.withLock {
                if (generation != rotationGeneration || listening.value.pauseHistory) return@withLock
                withContext(Dispatchers.IO) {
                    if (!queued) runCatching { discoveryMemory.recordImpressions(tracks, now) }
                    recommendationStore.update { state ->
                        state.copy(rotation = state.rotation.remember(tracks, now, queued))
                    }
                }
            }
        }
    }

    private fun recordRecommendation(
        sectionId: String,
        kind: RecommendationFeedbackKind,
        features: DoubleArray?,
        good: Boolean,
        arm: BanditArm? = null,
    ) {
        if (listening.value.pauseHistory) return
        val generation = rotationGeneration
        viewModelScope.launch {
            recWrites.withLock {
                if (listening.value.pauseHistory || generation != rotationGeneration) return@withLock
                val updated = withContext(Dispatchers.IO) {
                    if (arm != null) {
                        val outcome = if (good) ListenOutcome.Complete else ListenOutcome.InstantSkip
                        banditState = ContextualBandit.update(banditState, arm, outcome,
                            isReplay = kind == RecommendationFeedbackKind.Repeat,
                            isFavourite = kind == RecommendationFeedbackKind.Save,
                            nowMs = System.currentTimeMillis())
                        banditStore.save(banditState)
                    }
                    recommendationStore.update { state ->
                        RecommendationFeedback.apply(state, sectionId, kind, features, good)
                    }
                }
                recommendationQuality.value = updated.quality
            }
        }
    }

    private fun handleRecommendationOutcome(
        track: Track,
        outcome: ListenOutcome,
        isReplay: Boolean,
        fromInsert: Boolean = false,
        playTimeMs: Long = 0L,
    ) {
        val key = recTrackKey(track)
        val context = activeRecommendationContext(key)?.takeIf { it.started } ?: return
        // A completion or play outcome only belongs to the recommendation that is playing now.
        if (!outcome.isSkip && engine.state.value.current?.let(::recTrackKey) != key) return
        val decision = RecommendationOutcomeTracker.decide(
            state = context.state,
            outcome = outcome,
            isReplay = isReplay,
            fromInsert = fromInsert,
            playTimeMs = playTimeMs,
            engagedThresholdMs = PlayTracker.ENGAGED_THRESHOLD_MS,
        )
        context.state = decision.state
        for (kind in decision.kinds) {
            recordRecommendation(context.sectionId, kind, context.features, RecommendationFeedback.goodOutcome(kind), context.arm)
        }
    }

    /** Reuse the same related tracks as Now Playing. A listen never starts a new search here. */
    private fun updateSession(seed: Track? = sessionSeed) {
        sessionJob?.cancel()
        val saved = listening.value
        sessionSeed = seed?.takeUnless {
            saved.pauseHistory || saved.isHidden(it) || recTrackKey(it) in skippedThisSession
        }
        val anchor = sessionSeed
        if (anchor == null) {
            sessionSection.value = null
            return
        }
        if (!foreground) return
        sessionJob = viewModelScope.launch {
            delay(200)
            val now = System.currentTimeMillis()
            val pending = pendingPlay
            val neighbours = if (engine.state.value.current?.sameAs(anchor) == true) related.value else emptyList()
            val pool = neighbours + picks.value.tracks + discovery.feed.value.tracks + library.value.tracks +
                forYouSections.value.flatMap { section -> section.cards.map { it.track } } +
                saved.favourites.take(60) + saved.playlists.asSequence().flatMap { it.tracks.asSequence() }.take(80)
            try {
                val (history, model, artistGenres) = withContext(Dispatchers.IO) {
                    Triple(
                        SessionPicks.settled(historyStore.recentHistoryForRanking(now - TasteEngine.WEEK_MS,
                            positiveLimit = 120, skipLimit = 60), pending),
                        recommendationStore.load(),
                        graphCache.allFreshGenres(),
                    )
                }
                val hour = currentHour()
                val (snapshot, section) = withContext(Dispatchers.Default) {
                    val snapshot = tasteSnapshotFor(saved, history, now, hour, artistGenres).copy(rotation = model.rotation)
                    snapshot to SessionPicks.build(anchor, neighbours, pool, saved, snapshot, model)
                }
                if (listening.value.pauseHistory || sessionSeed != anchor) return@launch
                lastTasteSnapshot = snapshot
                sessionSection.value = section?.copy(cards = section.cards.filterNot {
                    recTrackKey(it.track) in skippedThisSession || listening.value.isHidden(it.track)
                })?.takeIf { it.cards.isNotEmpty() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                sessionSection.value = null
            }
        }
    }

    private fun invalidateTaste() {
        tasteRevision++
        forYouBuiltDay = -1L
    }

    private fun onSkipped(track: Track) {
        val key = recTrackKey(track)
        if (!skippedThisSession.add(key)) return
        picks.value = picks.value.copy(tracks = picks.value.tracks.filterNot { it.sameAs(track) })
        pickReasons.value = pickReasons.value.filterNot { it.track.sameAs(track) }
        if (skippedThisSession.size > 80) skippedThisSession.remove(skippedThisSession.first())
        invalidateTaste()
        hideFromSuggestions(track)
        if (sessionSeed?.sameAs(track) == true) {
            updateSession(listening.value.recent.firstOrNull { recTrackKey(it) !in skippedThisSession })
        }
    }

    private fun hideFromSuggestions(track: Track) {
        fun RecommendationSection.without() = copy(cards = cards.filterNot { it.track.sameAs(track) })
        sessionSection.value = sessionSection.value?.without()?.takeIf { it.cards.isNotEmpty() }
        forYouSections.value = forYouSections.value.map { it.without() }.filter { it.cards.isNotEmpty() }
    }

    fun openForYou() {
        viewModelScope.launch {
            if (listening.value.pauseHistory) {
                refreshForYou()
                return@launch
            }
            if (forYouSections.value.isEmpty() && tasteRevision == 0L) {
                val cached = withContext(Dispatchers.IO) { forYouCache.load() }
                if (listening.value.pauseHistory) return@launch
                if (!listening.value.strictDiscoveryMode && tasteRevision == 0L && cached != null && cached.sections.isNotEmpty() && forYouSections.value.isEmpty()) {
                    forYouSections.value = cached.sections.map { row ->
                        row.copy(cards = row.cards.filterNot { listening.value.isHidden(it.track) })
                    }.filter { it.cards.isNotEmpty() }
                    forYouBuiltDay = cached.dayKey
                    forYouRefreshedAtMs = cached.savedAtMs
                    forYouAdventure = cached.adventure?.let(AdventureLevel::fromKey)
                }
                val state = withContext(Dispatchers.IO) { recommendationStore.load() }
                recommendationQuality.value = state.quality
            }
            val now = System.currentTimeMillis()
            val stale = forYouSections.value.isEmpty() ||
                forYouBuiltDay != TasteEngine.dayKey(now) ||
                forYouAdventure != listening.value.adventure ||
                now - forYouRefreshedAtMs > forYouFreshMs
            if (stale && forYouJob?.isActive != true) refreshForYou()
        }
    }

    fun refreshForYou() {
        val now = System.currentTimeMillis()
        val listeningNow = listening.value
        if (listeningNow.offlineMode) {
            forYouJob?.cancel()
            forYouNotice.value = "Offline mode is on. Turn it off to load new recommendations."
            forYouLoading.value = false
            return
        }
        if (listeningNow.pauseHistory) {
            forYouJob?.cancel()
            forYouSections.value = emptyList()
            forYouNotice.value = "Pause history is on. Turn it off to get personal recommendations."
            forYouLoading.value = false
            forYouBuiltDay = -1L
            recommendationContexts.clear()
            skippedThisSession.clear()
            pendingPlay = null
            updateSession(null)
            lastTasteSnapshot = null
            viewModelScope.launch(Dispatchers.IO) { forYouCache.clear() }
            return
        }
        forYouJob?.cancel()
        if (listeningNow.strictDiscoveryMode) forYouSections.value = forYouSections.value.filterNot {
            it.kind == SmartSection.DiscoverWeekly || it.kind == SmartSection.FreshReleases
        }
        forYouLoading.value = true
        forYouNotice.value = null
        val revision = tasteRevision
        forYouJob = viewModelScope.launch {
            try {
                val hour = currentHour()
                val events = withContext(Dispatchers.IO) {
                    runCatching {
                        historyStore.recentHistoryForRanking(
                            skipSinceMs = now - 120L * TasteEngine.DAY_MS,
                            positiveLimit = 600L,
                            skipLimit = 300L,
                        )
                    }.getOrDefault(emptyList())
                }
                val pending = pendingPlay
                val (state, durable, artistGenres) = withContext(Dispatchers.IO) {
                    Triple(recommendationStore.load(), historyStore.durableTracks(now), graphCache.allFreshGenres())
                }
                val (snapshot, requests) = withContext(Dispatchers.Default) {
                    val taste = TasteEngine.snapshot(listeningNow, SessionPicks.settled(events, pending), now, hour,
                        durable = durable, rotation = state.rotation, artistGenres = artistGenres)
                    taste to SmartSectionPlanner.requests(taste, listeningNow, now, hour)
                }
                lastTasteSnapshot = snapshot
                val ranker = OnDeviceRanker.fromState(state.ranker)
                val sections = coroutineScope {
                    val memoryKeys = if (listeningNow.strictDiscoveryMode) withContext(Dispatchers.IO) {
                        discoveryMemory.backfillIfEmpty(historyStore, listeningNow, now)
                        discoveryMemory.familiarRecordingKeys()
                    } else emptySet()
                    val sources = SectionSources(this, memoryKeys)
                    val gate = Semaphore(3)
                    val completed = mutableMapOf<String, RecommendationSection>()
                    val previous = forYouSections.value.associateBy { it.id }
                    fun visible(rows: Map<String, RecommendationSection>) = requests.mapNotNull { request ->
                        val row = rows[request.key] ?: return@mapNotNull null
                        val cards = row.cards.filterNot { listening.value.isHidden(it.track) || recTrackKey(it.track) in skippedThisSession }
                        if (cards.isEmpty() && row.notice == null) null else row.copy(cards = cards)
                    }
                    requests.map { request ->
                        launch {
                            val row = withContext(Dispatchers.Default) {
                                gate.withPermit {
                                    buildForYouSection(request, snapshot, listeningNow, ranker, now, hour, state.quality, sources)
                                }
                            }
                            ensureActive()
                            completed[row.id] = row
                            // Preserve the old row during a transient failure. Emit every successful
                            // row immediately in planner order, even when a later provider stalls.
                            if (row.cards.isEmpty() && previous[row.id]?.cards?.isNotEmpty() == true &&
                                row.notice != null) completed[row.id] = previous.getValue(row.id)
                            if (!listening.value.pauseHistory) forYouSections.value = visible(previous + completed)
                        }
                    }.joinAll()
                    visible(completed)
                }
                ensureActive()
                if (listening.value.pauseHistory) return@launch
                forYouSections.value = sections
                forYouBuiltDay = if (tasteRevision == revision) TasteEngine.dayKey(now) else -1L
                forYouAdventure = listeningNow.adventure
                forYouRefreshedAtMs = System.currentTimeMillis()
                if (sections.any { it.cards.isNotEmpty() }) {
                    if (revision == tasteRevision) withContext(Dispatchers.IO) {
                        forYouCache.save(sections, now, listeningNow.adventure.name)
                    }
                } else {
                    forYouNotice.value = "No playable picks right now. Check your connection and refresh."
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                forYouNotice.value = "Could not refresh recommendations right now."
            } finally {
                if (forYouJob == coroutineContext[Job]) forYouLoading.value = false
            }
        }
    }

    /** Memoize requests only within this refresh. Concurrent rows share one provider call. */
    private inner class SectionSources(private val scope: CoroutineScope, val familiar: Set<String>) {
        private val lock = Mutex()
        private val calls = mutableMapOf<String, Deferred<Feed?>>()
        suspend fun get(key: String, load: suspend () -> Feed?): Feed? {
            val work = lock.withLock {
                calls.getOrPut(key) {
                    scope.async(Dispatchers.IO) {
                        try {
                            withTimeoutOrNull(8_000L) { load() }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
            return work.await()
        }
    }

    /** One artist and one album per refresh. Reuse the response across discovery shelves. */
    private suspend fun SectionSources.albumTracks(artist: String, now: Long): List<Track> {
        if (listening.value.offlineMode || listening.value.pauseHistory || artist.isBlank()) return emptyList()
        return get("album:$artist") {
            val albums = spotify.browse(artist, 0, SearchFilter.Albums).collections
                .filter { it.kind == CollectionKind.Album &&
                    RecommendationEngine.primaryArtistKey(it.subtitle.substringBefore(" · ")) ==
                        RecommendationEngine.primaryArtistKey(artist) }
            if (albums.isEmpty()) return@get null
            val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val latest = albums.firstOrNull { it.subtitle.substringAfterLast(" · ").toIntOrNull() == year }
            val index = (TasteEngine.dayKey(now) % albums.size).toInt()
            val album = if (index % 2 == 0) latest ?: albums[index] else albums[index]
            val tracks = spotify.collection(album, 0).tracks
                .filter { it.durationMs > 0L && it.hasPlaybackSource() }
            Feed(tracks = tracks, heading = album.subtitle.substringAfterLast(" · "))
        }?.tracks.orEmpty()
    }

    private suspend fun buildForYouSection(
        request: SectionRequest,
        snapshot: TasteSnapshot,
        listeningNow: Listening,
        ranker: OnDeviceRanker,
        now: Long,
        hour: Int,
        quality: RecommendationQuality,
        sources: SectionSources,
    ): RecommendationSection {
        fun result(cards: List<RecommendationCard>, notice: String? = null) = RecommendationSection(
            id = request.key,
            kind = request.kind,
            title = request.title,
            subtitle = request.subtitle,
            cards = cards,
            loading = false,
            notice = notice,
        )
        val artists = (snapshot.topArtists + listeningNow.favourites.map { it.artist.name })
            .filter { RecommendationEngine.isHideableArtist(it) &&
                RecommendationEngine.primaryArtistKey(it) !in listeningNow.hiddenArtists }.distinct().take(12)
        val artist = artists.getOrNull((TasteEngine.dayKey(now) % artists.size.coerceAtLeast(1)).toInt())
        if (request.localOnly) {
            val base = SmartSectionPlanner.rankLocal(request, snapshot, listeningNow, now, hour, ranker, limit = 12, quality = quality)
            if (request.kind == SmartSection.HiddenGems && !listeningNow.pauseHistory) {
                val loved = (listeningNow.favourites.map { it.artist.name } + snapshot.topArtists).toSet()
                val topKeys = allStats.value.topTracks.mapTo(HashSet()) { RecommendationEngine.trackKey(it.track) } +
                    snapshot.trackSignals.values.filter { it.plays >= 2 }.mapTo(HashSet()) { RecommendationEngine.trackKey(it.track) }
                val album = artist?.let { sources.albumTracks(it, now) }.orEmpty()
                val localPool = (album + listeningNow.playlists.flatMap { it.tracks } + listeningNow.recent)
                    .filter { !snapshot.coolingDown(it) && snapshot.rotation.penalty(it, now) < 1.0 }
                val memMap = withContext(Dispatchers.IO) { discoveryMemory.lookup(localPool) }
                val used = base.mapTo(HashSet()) { DiscoveryVariant.recordingKey(it.track) }
                val deep = DeepCuts.pick(loved, topKeys, localPool.filter { DiscoveryVariant.recordingKey(it) !in used },
                    memMap, listeningNow, limit = maxOf(2, 12 - base.size))
                    .map { RecommendationCard(it, request.key, request.title, "Hidden gem from ${it.artist.name}", 0.5) }
                return result(base.take(12 - deep.size) + deep)
            }
            return result(base)
        }
        val candidates = LinkedHashMap<String, Track>()
        var notice: String? = null
        val seedTracks = request.seeds.take(if (request.kind == SmartSection.ContinueTheVibe) 2 else 1)
        for (seed in seedTracks) {
            if (seed.provider == youtube.name && seed.availability == Availability.Stream) {
                val matches = sources.get("related:" + recTrackKey(seed)) {
                    Feed(tracks = youtube.related(seed))
                }
                matches?.tracks?.forEach { candidates.putIfAbsent(recTrackKey(it), it) }
            }
        }
        val relatedKeys = candidates.keys.toSet()
        if (request.kind in setOf(SmartSection.DiscoverWeekly, SmartSection.FreshReleases) && artist != null) {
            sources.albumTracks(artist, now).forEach { candidates.putIfAbsent(recTrackKey(it), it) }
        }
        for (query in request.queries.take(2)) {
            if (candidates.values.count { it.hasPlaybackSource() && !listeningNow.isHidden(it) &&
                    !snapshot.coolingDown(it) && snapshot.rotation.penalty(it, now) < 1.0 } >= 24) break
            val feed = sources.get("query:" + query.trim().lowercase()) { catalogue.load(query) }
            if (feed == null) {
                if (notice == null) notice = "Some sources took too long. Tap Refresh to try again."
                continue
            }
            feed.notice?.let { if (notice == null) notice = it }
            feed.tracks.forEach { candidates.putIfAbsent("${it.provider}:${it.id}", it) }
        }
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val dated = if (request.kind == SmartSection.FreshReleases)
            candidates.values.filter { it.album?.releaseYear == year } else emptyList()
        val ranked = SmartSectionPlanner.rank(
            request = request,
            candidates = dated.ifEmpty { candidates.values.toList() },
            snapshot = snapshot,
            listening = listeningNow,
            nowMs = now,
            hourOfDay = hour,
            ranker = ranker,
            limit = 16, // Four reserves for cross-shelf deduplication.
            quality = quality,
            relatedKeys = relatedKeys,
            memoryKeys = sources.familiar,
        )
        val row = result(ranked, if (ranked.isEmpty()) notice else null)
        return if (dated.isEmpty()) row else row.copy(title = "Fresh Releases", subtitle = "Albums released in $year")
    }

    fun startSideB(opener: Track) {
        if (!opener.hasPlaybackSource()) {
            message.value = "This track cannot be played directly."
            return
        }
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideBSearchJob?.cancel()
        sideBCandidates = emptyList()
        sideBSnapshot = null
        sideBArtistGenres = emptyMap()
        sideBGraphEdges = emptyMap()
        sideBSimilarEdges = emptyMap()
        sideB.update { SideBState(open = true, opener = opener, revision = it.revision + 1) }
    }

    fun closeSideB() {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideBSearchJob?.cancel()
        sideBCandidates = emptyList()
        sideBSnapshot = null
        sideBArtistGenres = emptyMap()
        sideBGraphEdges = emptyMap()
        sideBSimilarEdges = emptyMap()
        sideB.update { SideBState(revision = it.revision + 1) }
    }

    fun selectSideBOpener(opener: Track) {
        if (!opener.hasPlaybackSource()) return
        val closer = sideB.value.closer
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        val sameAsCloser = closer != null && DiscoveryRotation.recording(closer) == DiscoveryRotation.recording(opener)
        sideB.update {
            it.copy(
                opener = opener,
                closer = if (sameAsCloser) null else it.closer,
                plan = null, error = null, notice = null,
                planning = false, enriching = false, refreshing = false,
                keptKeys = emptySet(), manualKeys = emptySet(),
                excludedRecordings = emptySet(), undo = null, expandedWhyKey = null,
                revision = it.revision + 1,
            )
        }
        if (closer != null && !sameAsCloser) selectSideBCloser(closer)
    }

    fun changeSideBCloser() {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideB.update {
            it.copy(
                closer = null, plan = null, error = null, notice = null,
                planning = false, enriching = false, refreshing = false,
                keptKeys = emptySet(), manualKeys = emptySet(),
                excludedRecordings = emptySet(), undo = null, expandedWhyKey = null,
                revision = it.revision + 1,
            )
        }
    }

    fun setSideBSourceTab(tab: SideBSourceTab) {
        sideB.update { it.copy(sourceTab = tab) }
    }

    fun searchSideB(query: String) {
        sideBSearchJob?.cancel()
        val trimmed = query.take(80)
        sideB.update { it.copy(searchQuery = trimmed, searching = trimmed.isNotBlank()) }
        if (trimmed.isBlank()) {
            sideB.update { it.copy(searchResults = emptyList(), searching = false) }
            return
        }
        sideBSearchJob = viewModelScope.launch {
            delay(250)
            val feed = try {
                if (listening.value.offlineMode || sideB.value.options.availability == SideBAvailability.DownloadedOnly)
                    withContext(Dispatchers.IO) {
                        Feed(trimmed, tracks = local.library.indexedTracks().page(trimmed, 0, 80).tracks.filter(::readableOffline))
                    }
                else withTimeoutOrNull(6_000L) { catalogue.load(trimmed.trim()) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            ensureActive()
            val tracks = feed?.tracks.orEmpty().filter { it.hasPlaybackSource() }
            sideB.update {
                if (it.searchQuery != trimmed) it else it.copy(searchResults = tracks, searching = false)
            }
        }
    }

    fun updateSideBOptions(options: SideBOptions) {
        val previous = sideB.value
        sideB.update { it.copy(options = options) }
        if (previous.options.availability != options.availability && previous.searchQuery.isNotBlank()) {
            searchSideB(previous.searchQuery)
        }
        val closer = sideB.value.closer
        if (sideB.value.opener != null && closer != null) selectSideBCloser(closer)
    }

    fun selectSideBCloser(closer: Track) {
        val opener = sideB.value.opener ?: return
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        var expectedRevision = 0L
        sideB.update {
            expectedRevision = it.revision + 1
            it.copy(
                closer = closer, plan = null, error = null, notice = null,
                planning = true, enriching = false, refreshing = false,
                keptKeys = emptySet(), manualKeys = emptySet(),
                excludedRecordings = emptySet(), undo = null, expandedWhyKey = null,
                revision = expectedRevision,
            )
        }
        sideBPlanJob = viewModelScope.launch {
            val saved = listening.value
            val nowMs = System.currentTimeMillis()
            val hour = currentHour()
            val options = if (saved.offlineMode) sideB.value.options.copy(availability = SideBAvailability.DownloadedOnly)
                else sideB.value.options
            val offline = options.availability == SideBAvailability.DownloadedOnly
            if (offline && !withContext(Dispatchers.IO) { readableOffline(opener) && readableOffline(closer) }) {
                sideB.update { it.copy(planning = false, error = "Save both the opening and closing songs before building an offline mix.") }
                return@launch
            }
            val devices = if (offline) withContext(Dispatchers.IO) { local.library.indexedTracks() } else library.value.tracks
            val baseCandidates = buildList {
                if (!saved.pauseHistory) {
                    addAll(related.value)
                    addAll(picks.value.tracks)
                    addAll(forYouSections.value.flatMap { s -> s.cards.map { it.track } })
                }
                addAll(saved.favourites)
                saved.playlists.forEach { addAll(it.tracks) }
                addAll(devices)
                if (!saved.pauseHistory) addAll(saved.recent)
                addAll(discovery.feed.value.tracks)
            }
            val recentEvents = if (saved.pauseHistory) emptyList() else withContext(Dispatchers.IO) {
                runCatching {
                    historyStore.recentHistoryForRanking(
                        skipSinceMs = nowMs - RecommendationEngine.WEEK_MS,
                        positiveLimit = 180L,
                        skipLimit = 80L,
                    )
                }.getOrDefault(emptyList())
            }
            val pending = pendingPlay
            val rankerState = if (saved.pauseHistory) RecommendationTasteState()
                else withContext(Dispatchers.IO) { recommendationStore.load() }
            val (snapshot, cachedGenres, cachedSimilar) = withContext(Dispatchers.Default) {
                val snap = if (saved.pauseHistory) null else tasteSnapshotFor(
                    saved,
                    SessionPicks.settled(recentEvents, pending),
                    nowMs,
                    hour,
                ).copy(rotation = rankerState.rotation)
                val artistKeys = (baseCandidates + opener + closer)
                    .map(Track::artist)
                    .map { RecommendationEngine.primaryArtistKey(it.name) }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val genres = mutableMapOf<String, Set<String>>()
                val similar = mutableMapOf<String, Set<String>>()
                for (key in artistKeys) {
                    graphCache.getMbid(key)?.genres?.takeIf { it.isNotEmpty() }?.let { genres[key] = it.toSet() }
                    graphCache.getSimilarEdges(key)?.takeIf { it.isNotEmpty() }?.let { edges ->
                        similar[key] = edges.map { RecommendationEngine.primaryArtistKey(it.targetName) }
                            .filter { it.isNotEmpty() }.toSet()
                    }
                }
                Triple(snap, genres, similar)
            }
            ensureActive()

            sideBCandidates = baseCandidates
            sideBSnapshot = snapshot
            sideBNowMs = nowMs
            sideBArtistGenres = cachedGenres
            sideBGraphEdges = emptyMap()
            sideBSimilarEdges = cachedSimilar

            val acousticMap = withContext(Dispatchers.IO) { applicationState.acoustics.cachedMap() }
            val offlineCheck: (Track) -> Boolean = { track ->
                readableOffline(track)
            }
            val firstOutcome = withContext(Dispatchers.Default) {
                SideBPlanner.plan(
                    opener = opener,
                    closer = closer,
                    candidates = baseCandidates,
                    listening = saved,
                    snapshot = snapshot,
                    nowMs = nowMs,
                    artistGenres = cachedGenres,
                    similarArtistEdges = cachedSimilar,
                    options = options,
                    acoustic = acousticMap,
                    isOfflineAvailable = offlineCheck,
                )
            }
            ensureActive()
            when (firstOutcome) {
                is SideBOutcome.Rejected -> {
                    sideB.update {
                        if (it.revision != expectedRevision) it
                        else it.copy(plan = null, error = firstOutcome.reason, planning = false, enriching = false)
                    }
                    return@launch
                }
                is SideBOutcome.Ready -> {
                    sideB.update {
                        if (it.revision != expectedRevision) it
                        else it.copy(plan = firstOutcome.plan, error = null, planning = false)
                    }
                }
            }

            val initialPlan = firstOutcome.plan
            val needsEnrichment = initialPlan.tracks.size < SideBPlanner.DEFAULT_TARGET ||
                initialPlan.connection == SideBConnection.Weak ||
                initialPlan.connection == SideBConnection.Insufficient
            val enrichOpener = opener.provider == youtube.name && opener.availability == Availability.Stream
            val enrichCloser = closer.provider == youtube.name && closer.availability == Availability.Stream
            if (offline || saved.pauseHistory || !needsEnrichment || (!enrichOpener && !enrichCloser)) return@launch

            sideB.update { if (it.revision != expectedRevision) it else it.copy(enriching = true) }
            val (openerRelated, closerRelated) = try {
                withTimeoutOrNull(4_500L) {
                    coroutineScope {
                        val a: Deferred<List<Track>>? = if (enrichOpener) async(Dispatchers.IO) {
                            runCatching { youtube.related(opener) }.getOrDefault(emptyList())
                        } else null
                        val b: Deferred<List<Track>>? = if (enrichCloser) async(Dispatchers.IO) {
                            runCatching { youtube.related(closer) }.getOrDefault(emptyList())
                        } else null
                        (a?.await().orEmpty()) to (b?.await().orEmpty())
                    }
                } ?: (emptyList<Track>() to emptyList())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList<Track>() to emptyList()
            }
            ensureActive()
            if (openerRelated.isEmpty() && closerRelated.isEmpty()) {
                sideB.update { if (it.revision != expectedRevision) it else it.copy(enriching = false) }
                return@launch
            }
            val graphEdges = mutableMapOf<String, Set<String>>()
            if (openerRelated.isNotEmpty()) {
                graphEdges[recTrackKey(opener)] = openerRelated.mapTo(HashSet(), ::recTrackKey)
            }
            if (closerRelated.isNotEmpty()) {
                graphEdges[recTrackKey(closer)] = closerRelated.mapTo(HashSet(), ::recTrackKey)
            }
            val mergedCandidates = openerRelated + closerRelated + baseCandidates
            val enrichedOutcome = withContext(Dispatchers.Default) {
                SideBPlanner.plan(
                    opener = opener,
                    closer = closer,
                    candidates = mergedCandidates,
                    listening = listening.value,
                    snapshot = snapshot,
                    nowMs = nowMs,
                    artistGenres = cachedGenres,
                    graphEdges = graphEdges,
                    similarArtistEdges = cachedSimilar,
                    usedOnlineEnrichment = true,
                    options = options,
                    acoustic = acousticMap,
                    isOfflineAvailable = offlineCheck,
                )
            }
            ensureActive()
            if (enrichedOutcome is SideBOutcome.Ready) {
                sideB.update {
                    if (it.revision != expectedRevision || it.opener != opener || it.closer != closer) it
                    else {
                        sideBCandidates = mergedCandidates
                        sideBGraphEdges = graphEdges
                        it.copy(plan = enrichedOutcome.plan, enriching = false)
                    }
                }
            } else {
                sideB.update { if (it.revision != expectedRevision) it else it.copy(enriching = false) }
            }
        }
    }

    fun moveSideBIntermediate(from: Int, to: Int) {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideB.update { current ->
            val plan = current.plan ?: return@update current
            val mids = plan.intermediates.toMutableList()
            if (from !in mids.indices || to !in mids.indices || from == to) return@update current
            val undo = SideBUndo(plan, current.keptKeys, current.manualKeys, current.excludedRecordings)
            val moved = mids.removeAt(from)
            mids.add(to, moved)
            current.copy(
                plan = SideBPlanner.edited(plan, mids, listening.value, sideBSnapshot, sideBNowMs,
                    sideBArtistGenres, sideBGraphEdges, sideBSimilarEdges),
                manualKeys = current.manualKeys + DiscoveryRotation.recording(moved),
                undo = undo,
                notice = null,
                enriching = false,
                refreshing = false,
                revision = current.revision + 1,
            )
        }
    }

    fun removeSideBIntermediate(index: Int) {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideB.update { current ->
            val plan = current.plan ?: return@update current
            val mids = plan.intermediates.toMutableList()
            if (index !in mids.indices) return@update current
            val undo = SideBUndo(plan, current.keptKeys, current.manualKeys, current.excludedRecordings)
            val removed = mids.removeAt(index)
            val removedKey = DiscoveryRotation.recording(removed)
            current.copy(
                plan = SideBPlanner.edited(plan, mids, listening.value, sideBSnapshot, sideBNowMs,
                    sideBArtistGenres, sideBGraphEdges, sideBSimilarEdges),
                keptKeys = current.keptKeys - removedKey,
                manualKeys = current.manualKeys - removedKey,
                excludedRecordings = current.excludedRecordings + removedKey,
                expandedWhyKey = if (current.expandedWhyKey == removedKey) null else current.expandedWhyKey,
                undo = undo,
                notice = "Removed ${removed.title}.",
                enriching = false,
                refreshing = false,
                revision = current.revision + 1,
            )
        }
    }

    fun swapSideBSong(intermediateIndex: Int) {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        val current = sideB.value
        val plan = current.plan ?: return
        val candidates = sideBCandidates
        val saved = listening.value
        val snap = sideBSnapshot
        val now = sideBNowMs
        val genres = sideBArtistGenres
        val graph = sideBGraphEdges
        val similar = sideBSimilarEdges
        sideB.value = current.copy(refreshing = true, enriching = false)
        sideBRefreshJob = viewModelScope.launch {
            val acousticMap = withContext(Dispatchers.IO) { applicationState.acoustics.cachedMap() }
            val offlineCheck: (Track) -> Boolean = { track ->
                readableOffline(track)
            }
            val result = withContext(Dispatchers.Default) {
                SideBPlanner.swapOne(
                    plan = plan,
                    intermediateIndex = intermediateIndex,
                    candidates = candidates,
                    listening = saved,
                    snapshot = snap,
                    nowMs = now,
                    artistGenres = genres,
                    graphEdges = graph,
                    similarArtistEdges = similar,
                    excludedRecordings = current.excludedRecordings,
                    acoustic = acousticMap,
                    isOfflineAvailable = offlineCheck,
                )
            }
            sideB.update { latest ->
                if (latest.revision != current.revision) return@update latest
                when (result) {
                    is SideBSwapResult.Unavailable -> current.copy(notice = result.message, enriching = false, refreshing = false)
                    is SideBSwapResult.Replaced -> {
                        val prevKey = DiscoveryRotation.recording(result.previous)
                        val undo = SideBUndo(plan, current.keptKeys, current.manualKeys, current.excludedRecordings)
                        current.copy(
                            plan = result.plan,
                            keptKeys = current.keptKeys - prevKey,
                            manualKeys = current.manualKeys - prevKey,
                            excludedRecordings = current.excludedRecordings + prevKey,
                            expandedWhyKey = if (current.expandedWhyKey == prevKey) null else current.expandedWhyKey,
                            undo = undo,
                            notice = "Swapped ${result.previous.title} for ${result.replacement.title}.",
                            enriching = false,
                            refreshing = false,
                            revision = current.revision + 1,
                        )
                    }
                }
            }
        }
    }

    fun toggleKeepSideBSong(intermediateIndex: Int) {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideB.update { current ->
            val plan = current.plan ?: return@update current
            val track = plan.intermediates.getOrNull(intermediateIndex) ?: return@update current
            val key = DiscoveryRotation.recording(track)
            val next = if (key in current.keptKeys) current.keptKeys - key else current.keptKeys + key
            current.copy(keptKeys = next, refreshing = false, enriching = false, revision = current.revision + 1)
        }
    }

    fun toggleSideBWhy(intermediateIndex: Int) {
        sideB.update { current ->
            val plan = current.plan ?: return@update current
            val track = plan.intermediates.getOrNull(intermediateIndex) ?: return@update current
            val key = DiscoveryRotation.recording(track)
            current.copy(expandedWhyKey = if (current.expandedWhyKey == key) null else key)
        }
    }

    fun dismissSideBNotice() {
        sideB.update { it.copy(notice = null) }
    }

    fun undoSideB() {
        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideB.update { current ->
            val undo = current.undo ?: return@update current
            current.copy(
                plan = undo.plan,
                keptKeys = undo.keptKeys,
                manualKeys = undo.manualKeys,
                excludedRecordings = undo.excludedRecordings,
                undo = null,
                notice = null,
                expandedWhyKey = null,
                enriching = false,
                refreshing = false,
                revision = current.revision + 1,
            )
        }
    }

    fun refreshSideBRemaining() {
        val current = sideB.value
        val plan = current.plan ?: return
        if (current.refreshing) return
        val expectedRevision = current.revision
        val expectedOpener = current.opener
        val expectedCloser = current.closer
        val saved = listening.value
        val playbackNow = engine.state.value
        val sameQueue = playbackNow.queue.map(::recTrackKey) == plan.tracks.map(::recTrackKey)
        val locked = HashSet<Int>()
        plan.intermediates.forEachIndexed { idx, track ->
            val recKey = DiscoveryRotation.recording(track)
            val alreadyPlayedOrPlaying = sameQueue && (idx + 1) <= playbackNow.index
            if (recKey in current.keptKeys || recKey in current.manualKeys || alreadyPlayedOrPlaying) {
                locked += idx
            }
        }
        val undoSnapshot = SideBUndo(plan, current.keptKeys, current.manualKeys, current.excludedRecordings)
        val candidatesSnapshot = sideBCandidates
        val snapSnapshot = sideBSnapshot
        val nowSnapshot = sideBNowMs
        val genresSnapshot = sideBArtistGenres
        val graphSnapshot = sideBGraphEdges
        val similarSnapshot = sideBSimilarEdges
        val excludedSnapshot = current.excludedRecordings

        sideBPlanJob?.cancel()
        sideBRefreshJob?.cancel()
        sideB.update {
            if (it.revision != expectedRevision) it else it.copy(refreshing = true, enriching = false, notice = null)
        }
        sideBRefreshJob = viewModelScope.launch {
            val refreshed = withContext(Dispatchers.Default) {
                SideBPlanner.refreshRemaining(
                    plan = plan,
                    lockedIntermediateIndices = locked,
                    candidates = candidatesSnapshot,
                    listening = saved,
                    snapshot = snapSnapshot,
                    nowMs = nowSnapshot,
                    artistGenres = genresSnapshot,
                    graphEdges = graphSnapshot,
                    similarArtistEdges = similarSnapshot,
                    excludedRecordings = excludedSnapshot,
                    acoustic = applicationState.acoustics.cachedMap(),
                    isOfflineAvailable = { track ->
                        readableOffline(track)
                    },
                )
            }
            ensureActive()
            val latestPlayback = engine.state.value
            val playbackAdvanced = latestPlayback.queueGeneration != playbackNow.queueGeneration || sameQueue && (
                latestPlayback.queue.map(::recTrackKey) != plan.tracks.map(::recTrackKey) ||
                    latestPlayback.index != playbackNow.index
                )
            sideB.update { latest ->
                // Discard stale results if the user edited, swapped, closed, changed destination, or the active Side B queue changed mid-refresh.
                if (playbackAdvanced || latest.revision != expectedRevision || latest.opener != expectedOpener || latest.closer != expectedCloser) {
                    if (latest.revision == expectedRevision && playbackAdvanced) latest.copy(refreshing = false) else latest
                } else if (refreshed == plan) {
                    latest.copy(refreshing = false, notice = "No newer matching tracks available right now.")
                } else {
                    latest.copy(
                        plan = refreshed,
                        undo = undoSnapshot,
                        refreshing = false,
                        expandedWhyKey = null,
                        notice = "Refreshed unlocked songs.",
                        revision = latest.revision + 1,
                    )
                }
            }
        }
    }

    fun saveSideBPlaylist(requestedName: String) {
        val plan = sideB.value.plan ?: return
        val base = requestedName.trim().ifBlank { plan.defaultPlaylistName() }
        var savedName = ""
        change(
            edit = { current ->
                savedName = current.uniquePlaylistName(base)
                current.saveQueueAsPlaylist(savedName, plan.tracks)
            },
            onSaved = {
                if (savedName.isNotEmpty()) message.value = "Saved \"$savedName\"."
            },
        )
    }

    fun playSideB() {
        val plan = sideB.value.plan ?: return
        if (plan.tracks.isEmpty()) return
        val name = plan.defaultPlaylistName()
        autoplayJob?.cancel()
        viewModelScope.launch {
            val offline = listening.value.offlineMode || plan.options.availability == SideBAvailability.DownloadedOnly
            val missing = if (offline) withContext(Dispatchers.IO) { plan.tracks.firstOrNull { !readableOffline(it) } } else null
            if (sideB.value.plan !== plan) return@launch
            if (missing != null) {
                sideB.update { it.copy(notice = "Save “${missing.title}” or replace it before playing offline.") }
                return@launch
            }
            val mode = if (offline) QueueMode.Offline else QueueMode.SideB
            engine.playQueue(Playlist(name, plan.tracks), plan.tracks.first(), 0, mode)
            closeSideB()
        }
    }

    private var searchQueueJob: Job? = null

    /** Plays a search result with a queue of related songs, not other versions of the same song. */
    fun playSearchTrack(feed: Feed, track: Track) {
        val name = feed.heading ?: "Search"
        if (listening.value.offlineMode) {
            searchQueueJob?.cancel()
            searchQueueJob = viewModelScope.launch {
                val radio = withContext(Dispatchers.IO) {
                    OfflineRadio.build(track, local.library.indexedTracks().filter(::readableOffline), listening.value)
                }
                if (listening.value.offlineMode) engine.playQueue(Playlist("Offline radio", listOf(track) + radio),
                    track, 0, QueueMode.Offline)
            }
            return
        }
        val initial = SimilarQueueBuilder.build(track, emptyList(), feed.tracks.filterNot(listening.value::isHidden))
        engine.play(Playlist(name, initial), track)
        searchQueueJob?.cancel()
        if (track.provider != youtube.name || track.availability != Availability.Stream) return
        val initialKeys = initial.map(::recTrackKey)
        searchQueueJob = viewModelScope.launch {
            val related = try {
                withTimeoutOrNull(8_000L) { youtube.related(track) }.orEmpty()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            if (related.isEmpty()) return@launch
            val current = engine.state.value.queue
            if (current.map(::recTrackKey) != initialKeys || engine.state.value.current?.sameAs(track) != true)
                return@launch
            // Put related songs right after the picked track and keep search results as fallback.
            val extras = SimilarQueueBuilder.append(track, current, related.filterNot {
                listening.value.isHidden(it) || recTrackKey(it) in skippedThisSession
            })
            if (extras.isEmpty()) return@launch
            for (extra in extras) engine.append(extra)
            for (offset in extras.indices) engine.move(current.size + offset, 1 + offset)
        }
    }

    fun playRecommendation(section: RecommendationSection, track: Track) {
        if (listening.value.pauseHistory || listening.value.isHidden(track)) return
        val now = System.currentTimeMillis()
        val hour = currentHour()
        val listeningNow = listening.value
        val snapshot = lastTasteSnapshot ?: tasteSnapshotFor(listeningNow, emptyList(), now, hour)
        val tracks = section.cards.map { it.track }.filter {
            it.hasPlaybackSource() && !listeningNow.isHidden(it) &&
                (it.sameAs(track) || recTrackKey(it) !in skippedThisSession)
        }
        val start = tracks.indexOfFirst { it.sameAs(track) }
        if (start < 0) return
        recommendationContexts.clear()
        val favouriteArtists = listeningNow.favourites.flatMapTo(hashSetOf()) {
            RecommendationEngine.splitArtistTokens(it.artist.name)
        }
        for (index in start..tracks.lastIndex) {
            val candidate = tracks[index]
            registerRecommendationContext(recTrackKey(candidate), RecommendationPlayContext(
                sectionId = section.id,
                arm = if (section.id == "home") homeArms[recTrackKey(candidate)] else null,
                features = RankerFeatures.extract(candidate, snapshot, listeningNow, hour,
                    favourite = RecommendationEngine.splitArtistTokens(candidate.artist.name).any { it in favouriteArtists }),
                atMs = now,
                previousKey = tracks.getOrNull(index - 1)?.let(::recTrackKey),
            ))
        }
        engine.play(Playlist(section.title, tracks), track)
    }

    fun notForMe(track: Track) {
        val key = recTrackKey(track)
        val sectionId = (listOfNotNull(sessionSection.value) + forYouSections.value).firstOrNull { section -> section.cards.any { it.track.sameAs(track) } }?.id
            ?: activeRecommendationContext(key)?.sectionId
        val snapshot = lastTasteSnapshot
        val features = snapshot?.let { RankerFeatures.extract(track, it, listening.value, currentHour()) }
        if (sectionId != null) {
            recordRecommendation(sectionId, RecommendationFeedbackKind.NotForMe, features, good = false)
        }
        recommendationContexts.remove(key)
        hideFromSuggestions(track)
        change { it.hideTrack(track) }
    }

    val mixes = MutableStateFlow(Feed())
    private var mixesJob: Job? = null
    val selectedMood = MutableStateFlow<Mood?>(null)
    val moodFeed = MutableStateFlow(Feed())
    private var moodJob: Job? = null
    private val moodCache = mutableMapOf<Mood, Pair<Long, Feed>>()
    private val moodRounds = mutableMapOf<Mood, Int>()

    fun openMood(mood: Mood, refresh: Boolean = false) {
        selectedMood.value = mood
        val now = System.currentTimeMillis()
        if (!refresh) {
            moodCache[mood]?.takeIf { now - it.first < 600_000L && it.second.tracks.isNotEmpty() }?.let {
                moodJob?.cancel()
                moodFeed.value = it.second
                return
            }
        }
        val round = if (refresh) {
            val next = (moodRounds[mood] ?: 0) + 1
            moodRounds[mood] = next
            next
        } else {
            moodRounds[mood] ?: 0
        }
        val queries = mood.queriesFor(round = round, count = 2)
        moodJob?.cancel()
        moodFeed.value = Feed(heading = mood.label, loading = true)
        moodJob = viewModelScope.launch {
            val loaded = coroutineScope {
                queries.map { query ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(18_000) { catalogue.load(query) } ?: Feed(query)
                    }
                }.awaitAll()
            }
            val combined = buildList {
                val lists = loaded.map { it.tracks }
                for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
                    for (list in lists) list.getOrNull(i)?.let(this::add)
                }
            }
            val nowMs = System.currentTimeMillis()
            val currentListening = listening.value
            val (events, rotation, artistGenres) = withContext(Dispatchers.IO) {
                val loadedEvents = if (currentListening.pauseHistory) emptyList() else runCatching {
                    historyStore.recentHistoryForRanking(skipSinceMs = nowMs - RecommendationEngine.WEEK_MS)
                }.getOrDefault(emptyList())
                val loadedRotation = if (currentListening.pauseHistory) RotationHistory() else runCatching {
                    recommendationStore.load().rotation
                }.getOrDefault(RotationHistory())
                Triple(loadedEvents, loadedRotation, graphCache.allFreshGenres())
            }
            val recentEvents = SessionPicks.settled(events, pendingPlay)
            val stats = allStats.value
            val paused = currentListening.pauseHistory
            val qSkipRate = recommendationQuality.value.overall.let { if (!paused && it.plays >= 6) it.skipRate else 0.0 }
            val bandit = if (paused) BanditState() else banditState
            val ranked = withContext(Dispatchers.Default) {
                val candidates = combined.map { track ->
                    val pk = RecommendationEngine.primaryArtistKey(track.artist.name)
                    val alignment = mood.genreAlignment(artistGenres[pk].orEmpty())
                    GraphCandidate(
                        track = track,
                        source = RecommendationSource.SearchFallback,
                        edgeWeight = (0.5 + alignment * 0.35).coerceIn(0.05, 1.0),
                        seedLabel = mood.label,
                    )
                }
                CalibratedReranker.rank(
                    candidates = candidates,
                    listening = if (paused) Listening(pauseHistory = true, hiddenTrackKeys = currentListening.hiddenTrackKeys,
                        hiddenArtists = currentListening.hiddenArtists) else currentListening,
                    artistGenres = artistGenres,
                    banditState = bandit,
                    topArtists = if (paused) emptyList() else stats.topArtists,
                    topTracks = if (paused) emptyList() else stats.topTracks,
                    forgotten = if (paused) emptyList() else stats.forgotten,
                    recentEvents = recentEvents,
                    nowMs = nowMs,
                    limit = 24,
                    maxPerArtist = 2,
                    lambdaCal = 0.0,
                    seed = nowMs / (15L * 60L * 1000L) + mood.ordinal,
                    rotation = rotation,
                    adventure = currentListening.adventure,
                    qualitySkipRate = qSkipRate,
                ).map { it.track }.let { list ->
                    if (artistGenres.isEmpty()) list else {
                        // Tag-verified mood ordering: push conflicting genres below neutral/matching songs.
                        list.mapIndexed { idx, track ->
                            val pk = RecommendationEngine.primaryArtistKey(track.artist.name)
                            val alignment = mood.genreAlignment(artistGenres[pk].orEmpty())
                            Triple(track, alignment, idx)
                        }.sortedWith(
                            compareByDescending<Triple<Track, Double, Int>> { it.second >= 0.0 }
                                .thenByDescending { it.second }
                                .thenBy { it.third }
                        ).map { it.first }
                    }
                }
            }
            val notice = loaded.mapNotNull { it.notice }.distinct().joinToString(" ")
                .ifBlank { null }
                .takeIf { ranked.isEmpty() }
            val result = Feed(
                heading = mood.label,
                tracks = ranked,
                notice = notice,
                loading = false,
            )
            if (ranked.isNotEmpty()) moodCache[mood] = System.currentTimeMillis() to result
            if (selectedMood.value == mood) moodFeed.value = result
        }
    }

    fun closeMood() {
        selectedMood.value = null
    }

    fun refreshMixes() {
        mixesJob?.cancel()
        val snapshotListening = listening.value
        val stats = allStats.value
        val nowMs = System.currentTimeMillis()
        mixes.value = Feed(mixes.value.query, loading = true)
        mixesJob = viewModelScope.launch {
            val recentEvents = if (snapshotListening.pauseHistory) emptyList() else withContext(Dispatchers.IO) {
                runCatching {
                    historyStore.recentHistoryForRanking(skipSinceMs = nowMs - RecommendationEngine.WEEK_MS)
                }.getOrDefault(emptyList())
            }
            val effectiveListening = if (snapshotListening.pauseHistory) Listening(pauseHistory = true) else snapshotListening
            val settled = SessionPicks.settled(recentEvents, pendingPlay)
            val queries = RecommendationEngine.remixQueries(
                listening = effectiveListening,
                topArtists = if (snapshotListening.pauseHistory) emptyList() else stats.topArtists,
                topTracks = if (snapshotListening.pauseHistory) emptyList() else stats.topTracks,
                recentEvents = settled,
            )
            val found = LinkedHashMap<String, Track>()
            for (query in queries) {
                val tracks = try {
                    withTimeoutOrNull(6_000) { withContext(Dispatchers.IO) { youtube.remixes(query) } }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                tracks.orEmpty().forEach { found.putIfAbsent(it.id, it) }
                if (found.size >= 16) break
            }
            val ranked = if (snapshotListening.pauseHistory || (recentEvents.isEmpty() && stats.topArtists.isEmpty() && effectiveListening.preferredLanguages.isEmpty() && effectiveListening.preferredGenres.isEmpty())) {
                found.values.filterNot(snapshotListening::isHidden).take(12)
            } else withContext(Dispatchers.Default) {
                RecommendationEngine.rank(
                    candidates = found.values.toList(),
                    listening = effectiveListening,
                    topArtists = stats.topArtists,
                    topTracks = stats.topTracks,
                    recentEvents = settled,
                    nowMs = nowMs,
                    limit = 12,
                    maxPerArtist = 3,
                )
            }
            mixes.value = Feed(queries.first(), tracks = ranked)
        }
    }

    fun refreshPicks() {
        picksJob?.cancel()
        val nowMs = System.currentTimeMillis()
        val currentHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val snapshotListening = listening.value
        if (snapshotListening.offlineMode) {
            picks.value = Feed("", loading = false)
            pickReasons.value = emptyList()
            dailyMixes.value = emptyList()
            homeArms = emptyMap()
            return
        }
        if (snapshotListening.pauseHistory) {
            picks.value = Feed("", loading = false)
            pickReasons.value = emptyList()
            dailyMixes.value = emptyList()
            homeArms = emptyMap()
            return
        }
        val stats = allStats.value
        picksJob = viewModelScope.launch {
            val events = if (listening.value.pauseHistory) emptyList() else withContext(Dispatchers.IO) {
                runCatching {
                    historyStore.recentHistoryForRanking(skipSinceMs = nowMs - RecommendationEngine.WEEK_MS)
                }.getOrDefault(emptyList())
            }
            val recentEvents = SessionPicks.settled(events, pendingPlay)
            val seeds = RecommendationEngine.selectTasteSeeds(
                records = recentEvents,
                listening = snapshotListening,
                nowMs = nowMs,
                currentHour = currentHour,
            )
            val orderedSeeds = seeds.ordered()
            val rotation = withContext(Dispatchers.IO) { recommendationStore.load().rotation }
            val nonYtSeedQueries = orderedSeeds
                .filter { it.provider != youtube.name }
                .mapNotNull { seed ->
                    seed.artist.name.takeIf { RecommendationEngine.isHideableArtist(it) }?.let { "$it songs" }
                }
            val querySeeds = (
                RecommendationEngine.personalizedSeedQueries(
                    listening = snapshotListening,
                    topArtists = stats.topArtists,
                    topTracks = stats.topTracks,
                    recentEvents = recentEvents,
                ) + nonYtSeedQueries
                ).distinctBy { it.lowercase() }.take(3)
            // Keep the immediate anchor and rotate the second provider slot among distinct
            // weekly, time-of-day, recent and rediscovery artists without adding a request.
            val seedTracks = RecommendationEngine.radioSeeds(seeds, youtube.name, nowMs)
            val seedArtists = orderedSeeds
                .map { it.artist.name }
                .filter { RecommendationEngine.isHideableArtist(it) }
                .distinctBy { RecommendationEngine.primaryArtistKey(it) }
                .take(3)
            if (seedTracks.isEmpty() && seedArtists.isEmpty() && querySeeds.isEmpty()) {
                picks.value = Feed("", loading = false)
                pickReasons.value = emptyList()
                return@launch
            }
            val explicitStyle = snapshotListening.discoveryStyle?.takeIf { snapshotListening.discoveryQuery() != null }
            val heading = when {
                explicitStyle != null -> "$explicitStyle for you"
                seeds.periodTop != null -> "${seeds.period.label} picks"
                seeds.fresh.isNotEmpty() -> "Because you played ${seeds.fresh.first().title}"
                else -> "Picked for you"
            }
            val primary = querySeeds.firstOrNull().orEmpty()
            if (picks.value.tracks.isEmpty()) {
                picks.value = Feed(query = primary, heading = heading, loading = true)
            }

            // Bounded fast path: at most 2 YouTube radio calls and 1 Spotify neighborhood lookup.
            val primaryArtist = seedArtists.firstOrNull()
            val (ytGraphCandidates, spotifyNeighborhood) = coroutineScope {
                val radioJobs = seedTracks.map { seed ->
                    async(Dispatchers.IO) {
                        val tracks = runCatching { withTimeoutOrNull(8_000L) { youtube.related(seed) }.orEmpty() }
                            .getOrDefault(emptyList())
                        tracks.mapIndexed { idx, track ->
                            GraphCandidate(
                                track = track,
                                source = RecommendationSource.YouTubeRadio,
                                edgeWeight = (1.0 - idx * 0.06).coerceAtLeast(0.25),
                                seedLabel = seed.title,
                            )
                        }
                    }
                }
                val spotJob = async(Dispatchers.IO) {
                    if (primaryArtist == null) null else {
                        val key = RecommendationEngine.primaryArtistKey(primaryArtist)
                        graphCache.getNeighborhood(key)
                            ?: spotify.artistNeighborhood(primaryArtist)?.also { fetched ->
                                graphCache.putNeighborhood(key, fetched)
                            }
                    }
                }
                radioJobs.awaitAll().flatten() to spotJob.await()
            }

            val allEdges = ArrayList<ArtistEdge>()
            val snapshotForGraph = listening.value
            allEdges += withContext(Dispatchers.Default) {
                LocalCooccurrenceGraph.edgesForArtists(
                    seedArtists = seedArtists,
                    listening = snapshotForGraph,
                    recentEvents = recentEvents,
                    limit = 10,
                )
            }
            if (spotifyNeighborhood != null && primaryArtist != null) {
                spotifyNeighborhood.relatedArtists.forEachIndexed { idx, relatedName ->
                    allEdges += ArtistEdge(
                        targetName = relatedName,
                        source = RecommendationSource.SpotifyRelated,
                        weight = (1.0 - idx * 0.08).coerceAtLeast(0.35),
                        seedArtist = primaryArtist,
                    )
                }
            }
            for (artist in seedArtists) {
                val key = RecommendationEngine.primaryArtistKey(artist)
                graphCache.getSimilarEdges(key)?.let { cached -> allEdges += cached }
            }

            val seedKeys = seedArtists.mapTo(HashSet()) { RecommendationEngine.primaryArtistKey(it) }
            val consensus = RecommendationEngine.buildConsensusEdges(
                edges = allEdges,
                excludeArtistKeys = seedKeys,
                limit = 10,
            )
            val consensusByArtist = consensus.associateBy { it.targetKey }

            val candidatePool = ArrayList<GraphCandidate>(48)
            for (c in ytGraphCandidates) {
                val edge = consensusByArtist[RecommendationEngine.primaryArtistKey(c.track.artist.name)]
                candidatePool += if (edge != null) c.copy(sourceCount = edge.sourceCount + 1) else c
            }
            if (spotifyNeighborhood != null && primaryArtist != null) {
                spotifyNeighborhood.topTracks.forEachIndexed { idx, track ->
                    candidatePool += GraphCandidate(
                        track = track,
                        source = RecommendationSource.SpotifyRelated,
                        edgeWeight = (0.95 - idx * 0.06).coerceAtLeast(0.35),
                        seedLabel = primaryArtist,
                    )
                }
            }

            // Run at most 2 extra consensus or seed queries only when the graph pool is sparse.
            val extraTargets = if (explicitStyle != null || candidatePool.size < 16) {
                val consensusQueries = consensus.take(2).map { edge -> edge to "${edge.displayName} songs" }
                val fallbackQueries = if (consensusQueries.isEmpty() || explicitStyle != null) {
                    querySeeds.take(2).map { q -> null to q }
                } else emptyList()
                (consensusQueries + fallbackQueries).distinctBy { it.second.lowercase() }.take(2)
            } else emptyList()

            var loadNotice: String? = null
            if (extraTargets.isNotEmpty()) {
                val loaded = coroutineScope {
                    extraTargets.map { (edge, query) ->
                        async(Dispatchers.IO) {
                            edge to (withTimeoutOrNull(10_000L) { catalogue.load(query) } ?: Feed(query))
                        }
                    }.awaitAll()
                }
                loadNotice = loaded.mapNotNull { it.second.notice }.distinct().joinToString(" ").ifBlank { null }
                for ((edge, feed) in loaded) {
                    feed.tracks.forEachIndexed { idx, track ->
                        val decay = (1.0 - idx * 0.05).coerceAtLeast(0.3)
                        candidatePool += if (edge != null) {
                            GraphCandidate(
                                track = track,
                                source = edge.bestSource,
                                edgeWeight = (edge.weight * decay).coerceIn(0.2, 1.0),
                                seedLabel = edge.seedArtist,
                                sourceCount = edge.sourceCount,
                            )
                        } else {
                            GraphCandidate(
                                track = track,
                                source = RecommendationSource.SearchFallback,
                                edgeWeight = 0.35 * decay,
                            )
                        }
                    }
                }
            }

            val currentListening = listening.value
            if (currentListening.pauseHistory) return@launch
            val cachedGenres = withContext(Dispatchers.IO) { graphCache.allFreshGenres() }
            val (ranked, builtMixes, arms) = withContext(Dispatchers.Default) {
                val artistGenres = cachedGenres.toMutableMap()
                // Sparse network metadata must not disable clustering for new listeners.
                for (song in recentEvents.map { it.track } + currentListening.favourites.take(80) +
                    candidatePool.map { it.track }) {
                    val artist = RecommendationEngine.primaryArtistKey(song.artist.name)
                    if (artist.isBlank() || artistGenres[artist]?.isNotEmpty() == true) continue
                    val genres = TasteTagger.tagsFor(song).genres.filterNot { it == MusicGenre.World }
                    if (genres.isNotEmpty()) artistGenres[artist] = genres.mapTo(hashSetOf()) { it.label.lowercase() }
                }
                val (tasteProfile, _) = RecommendationEngine.buildProfile(
                    listening = currentListening,
                    topArtists = stats.topArtists,
                    topTracks = stats.topTracks,
                    forgotten = stats.forgotten,
                    recentEvents = recentEvents,
                    nowMs = nowMs,
                )
                val displayNames = buildMap {
                    for (t in currentListening.favourites + currentListening.recent + currentListening.playlists.flatMap { it.tracks } + recentEvents.map { it.track }) {
                        val pk = RecommendationEngine.primaryArtistKey(t.artist.name)
                        if (pk.isNotEmpty() && pk !in this) put(pk, t.artist.name)
                    }
                }
                val clusters = TasteProfileV3.buildTasteClusters(
                    profile = tasteProfile,
                    displayNames = displayNames,
                    artistGenres = artistGenres,
                    listening = currentListening,
                    recentEvents = recentEvents,
                )
                val longTermGenres = TasteProfileV3.targetGenreDistribution(tasteProfile, artistGenres)
                val session = TasteProfileV3.buildSessionContext(
                    recentEvents = recentEvents,
                    artistGenres = artistGenres,
                    listening = currentListening,
                    nowMs = nowMs,
                    currentHour = currentHour,
                    longTermGenres = longTermGenres,
                )
                val qSkipRate = recommendationQuality.value.overall.let { if (it.plays >= 6) it.skipRate else 0.0 }
                val ranked = CalibratedReranker.rank(
                    candidates = candidatePool,
                    listening = currentListening,
                    artistGenres = artistGenres,
                    clusters = clusters,
                    session = session,
                    banditState = banditState,
                    rotation = rotation,
                    topArtists = stats.topArtists,
                    topTracks = stats.topTracks,
                    forgotten = stats.forgotten,
                    recentEvents = recentEvents,
                    nowMs = nowMs,
                    limit = 16,
                    maxPerArtist = 2,
                    seed = nowMs / (15L * 60L * 1000L),
                    adventure = currentListening.adventure,
                    qualitySkipRate = qSkipRate,
                )
                val arms = ranked.associate { rec ->
                    val pk = RecommendationEngine.primaryArtistKey(rec.track.artist.name)
                    val genres = artistGenres[pk].orEmpty()
                    val bucket = TasteProfileV3.clusterBucketFor(rec.track, genres, clusters)
                    val isDiscovery = tasteProfile.scoreArtist(rec.track.artist.name) <= 0.0
                    recTrackKey(rec.track) to BanditArm(bucket, rec.source, isDiscovery)
                }
                val builtMixes = TasteProfileV3.buildDailyMixes(
                    clusters = clusters,
                    candidates = candidatePool,
                    rotation = rotation,
                    nowMs = nowMs,
                    recentEvents = recentEvents,
                    artistGenres = artistGenres,
                    listening = currentListening,
                )
                Triple(ranked, builtMixes, arms)
            }
            if (listening.value.pauseHistory) return@launch
            homeArms = arms
            dailyMixes.value = builtMixes
            val notice = loadNotice.takeIf { ranked.isEmpty() }
            picksRefreshedAtMs = System.currentTimeMillis()
            completedSincePicksRefresh = 0
            val visible = ranked.filterNot { recTrackKey(it.track) in skippedThisSession || listening.value.isHidden(it.track) }
            pickReasons.value = visible
            picks.value = Feed(
                query = primary,
                heading = heading,
                tracks = visible.map { it.track },
                notice = notice,
                loading = false,
            )

            if (sessionSeed != null && sessionSection.value == null) updateSession()

            // Warm at most 1 uncached seed artist in the background so Home never blocks on Wikidata or ListenBrainz.
            if (!listening.value.pauseHistory) {
                warmGraphEdgesInBackground(seedArtists)
            }
        }
    }

    private fun warmGraphEdgesInBackground(seedArtists: List<String>) {
        if (warmGraphJob?.isActive == true) return
        val target = seedArtists.firstOrNull { name ->
            val key = RecommendationEngine.primaryArtistKey(name)
            if (key.isEmpty()) return@firstOrNull false
            val cachedMbid = graphCache.getMbid(key)
            if (cachedMbid != null && cachedMbid.mbid == null) return@firstOrNull false
            graphCache.getSimilarEdges(key) == null
        } ?: return
        val key = RecommendationEngine.primaryArtistKey(target)
        warmGraphJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val cachedMbid = graphCache.getMbid(key)
                val mbid = if (cachedMbid != null) cachedMbid.mbid else {
                    val info = wikidataClient.resolveArtistInfo(target)
                    graphCache.putMbid(key, info?.mbid, info?.genres.orEmpty())
                    info?.mbid
                } ?: return@launch
                if (listening.value.pauseHistory) return@launch
                val edges = lbLabsClient.similarArtists(mbid, target, limit = 20)
                // Cache empty lists too so artists with no LB Labs data don't starve later seeds.
                graphCache.putSimilarEdges(key, edges)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
        }
    }

    private val applicationState = app as AuraApp
    internal val sound get() = applicationState.sound

    fun importCurve(uri: Uri) {
        val before = sound.state.value
        viewModelScope.launch {
            try {
                val profile = withContext(Dispatchers.IO) {
                    val resolver = applicationState.contentResolver
                    val name = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "AutoEq"
                    val text = requireNotNull(resolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val buffer = java.nio.CharBuffer.allocate(65537)
                        while (buffer.hasRemaining() && reader.read(buffer) > 0) Unit
                        String(buffer.array(), 0, buffer.position())
                    }
                    AutoEq.import(text, name.removeSuffix(".txt"), before.profile)
                }
                check(before == sound.state.value)
                sound.importCurve(profile)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message.value = "Couldn’t apply this profile. Select an AutoEq ParametricEQ file with a preamp and up to ten filters."
            }
        }
    }

    val sleepTimer = applicationState.sleepTimer
    private val ready = viewModelScope.async(Dispatchers.IO) { store.read() }

    private var voiceRequest: Job? = null

    fun playFromVoice(query: String) {
        voiceRequest?.cancel()
        voiceRequest = viewModelScope.launch {
            val queue = try {
                val saved = writes.withLock { ready.await(); listening.value }
                withContext(Dispatchers.IO) {
                    CarCatalogue(saved, local.library.indexedTracks(), catalogue.providers).queue("", query)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (queue == null) message.value = "No playable match in your library."
            else engine.play(Playlist("Voice search", queue.items), queue.items[queue.startIndex], queue.startIndex)
        }
    }

    fun setSleepTimer(timer: SleepTimer) {
        sleepTimer.value = timer
    }

    private class StaleLibrary : Exception()

    fun change(edit: (Listening) -> Listening) = change(edit = edit, onSaved = null)

    private fun change(edit: (Listening) -> Listening, onSaved: ((Listening) -> Unit)?) {
        viewModelScope.launch {
            writes.withLock {
                try {
                    ready.await()
                    val previous = listening.value
                    val updated = edit(previous)
                    if (updated != previous) {
                        withContext(NonCancellable) {
                            if (!withContext(Dispatchers.IO) { store.compareAndWrite(previous, updated) }) {
                                listening.value = withContext(Dispatchers.IO) { store.read() }
                                applicationState.publishPreferences(listening.value)
                                throw StaleLibrary()
                            }
                            applicationState.publishPreferences(updated)
                            listening.value = updated
                            if (previous.playlists !== updated.playlists || previous.favourites !== updated.favourites ||
                                previous.recent !== updated.recent || previous.pauseHistory != updated.pauseHistory) {
                                applicationState.libraryRevision.value++
                            }
                        }
                        onSaved?.invoke(updated)
                        val addedFavourites = if (updated.pauseHistory || updated.favourites === previous.favourites)
                            emptyList() else updated.favourites.filterNot(previous::favourite)
                        for (fav in addedFavourites) {
                            activeRecommendationContext(recTrackKey(fav))?.let { ctx ->
                                if (ctx.started && ctx.state.stage != RecommendationPlayStage.Skipped) {
                                    recordRecommendation(ctx.sectionId, RecommendationFeedbackKind.Save, ctx.features, good = true, arm = ctx.arm)
                                }
                            }
                        }
                        try {
                            applySettings(previous, updated)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            message.value = "Library saved. Reopen Orphic to apply playback settings."
                        }
                    } else {
                        onSaved?.invoke(previous)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: StaleLibrary) {
                    message.value = "Library changed. Review the latest version and try again."
                } catch (_: Exception) {
                    message.value = "Couldn’t save your library changes."
                }
            }
        }
    }

    private fun applySettings(previous: Listening, updated: Listening) {
        if (updated.offlineMode != previous.offlineMode || updated.wifiOnlyDownloads != previous.wifiOnlyDownloads ||
            updated.downloadStorageLimitMb != previous.downloadStorageLimitMb) resumeBatches()
        if (updated.offlineMode != previous.offlineMode) {
            applicationState.libraryRevision.value++
            if (updated.offlineMode) {
                stopRemote()
                engine.setVideoMode(false)
                autoplayJob?.cancel()
                countJob?.cancel()
                relatedJob?.cancel()
                lyricJob?.cancel()
                warmGraphJob?.cancel()
                closeSideB()
            }
            loadHome(updated)
            if (results.started) search(results.feed.value.query)
            refreshPicks()
            refreshForYou()
        }
        if (updated.favourites !== previous.favourites || updated.playlists !== previous.playlists ||
            updated.hiddenTrackKeys != previous.hiddenTrackKeys || updated.hiddenArtists != previous.hiddenArtists ||
            updated.pauseHistory != previous.pauseHistory || updated.preferredGenres != previous.preferredGenres ||
            updated.preferredLanguages != previous.preferredLanguages || updated.adventure != previous.adventure) {
            invalidateTaste()
            val added = updated.favourites.firstOrNull()?.takeIf {
                updated.favourites.size > previous.favourites.size && !previous.favourite(it)
            }
            updateSession(added ?: sessionSeed)
        }
        if (updated.pauseHistory != previous.pauseHistory) {
            rotationGeneration++
            applicationState.pauseHistory.value = updated.pauseHistory
            if (sideB.value.open) closeSideB()
            moodJob?.cancel()
            moodFeed.value = Feed()
            warmGraphJob?.cancel()
            autoplayJob?.cancel()
            autoplay.reset()
            if (!updated.pauseHistory) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { discoveryMemory.backfillIfEmpty(historyStore, updated, System.currentTimeMillis()) }
                        .onFailure { message.value = "Listening memory needs another refresh." }
                }
                forYouNotice.value = null
                updateSession(updated.recent.firstOrNull() ?: updated.favourites.firstOrNull())
            }
            refreshMixes()
        }
        if (updated.discoveryQuery() != previous.discoveryQuery() ||
            updated.pauseHistory != previous.pauseHistory ||
            updated.adventure != previous.adventure ||
            updated.preferredLanguages != previous.preferredLanguages ||
            updated.preferredGenres != previous.preferredGenres
        ) {
            moodCache.clear()
            refreshPicks()
        }
        if (updated.adventure != previous.adventure ||
            updated.preferredLanguages != previous.preferredLanguages ||
            updated.preferredGenres != previous.preferredGenres ||
            updated.pauseHistory != previous.pauseHistory ||
            updated.strictDiscoveryMode != previous.strictDiscoveryMode
        ) {
            if (forYouSections.value.isNotEmpty() || updated.pauseHistory) refreshForYou()
        }
        if (!updated.pauseHistory && (updated.favourites != previous.favourites || updated.playlists != previous.playlists)) {
            val prevFav = previous.favourites.mapTo(HashSet(), ::recTrackKey)
            val prevPl = previous.playlists.flatMapTo(HashSet()) { pl -> pl.tracks.map(::recTrackKey) }
            val added = updated.favourites.filter { recTrackKey(it) !in prevFav } +
                updated.playlists.flatMap { it.tracks }.filter { recTrackKey(it) !in prevPl }
            if (added.isNotEmpty()) {
                val now = System.currentTimeMillis()
                viewModelScope.launch(Dispatchers.IO) { runCatching { discoveryMemory.recordSaved(added, now) } }
            }
        }
        if (updated.playbackSpeed != previous.playbackSpeed) engine.setSpeed(updated.playbackSpeed)
        if (updated.playbackPitch != previous.playbackPitch) engine.setPitch(updated.playbackPitch)
        if (updated.audioQuality != previous.audioQuality || updated.mobileAudioQuality != previous.mobileAudioQuality) {
            applicationState.setAudioQuality(updated.audioQuality, updated.mobileAudioQuality)
        }
        applicationState.skipIntros.value = updated.sponsorBlockEnabled
        if (updated.skipSilence != previous.skipSilence) engine.setSkipSilence(updated.skipSilence)
        if (updated.loudnessNormalization != previous.loudnessNormalization) {
            engine.setLoudnessNormalization(updated.loudnessNormalization)
        }
        if (updated.eqEnabled != previous.eqEnabled || updated.eqBands != previous.eqBands || updated.bassBoost != previous.bassBoost) {
            applicationState.sound.legacy(updated)
        }
        if (updated.mediaCacheEnabled != previous.mediaCacheEnabled ||
            updated.cachePermissionConfirmed != previous.cachePermissionConfirmed) {
            engine.setMediaCacheEnabled(updated.mediaCacheEnabled && updated.cachePermissionConfirmed)
        }
    }

    fun clearLyricsCache() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                lyricsCache.clear()
                lyricsTranslator.clearCache()
                message.value = "Cleared lyrics and translation cache."
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message.value = "Couldn’t clear all cached lyrics. Please retry."
            }
        }
    }

    var exportingPlaylist: Playlist? = null
    fun finishPlaylistExport(uri: Uri?) {
        val playlist = exportingPlaylist
        exportingPlaylist = null
        if (uri == null) return
        if (playlist == null) {
            message.value = "Select the playlist again to export."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val text = playlist.toM3u()
                checkNotNull(applicationState.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
                message.value = if (text.contains("\n# Unlinked:")) "M3U exported. Private files are listed without paths."
                    else "M3U playlist exported."
            } catch (_: java.io.IOException) {
                message.value = "Couldn’t write the playlist file."
            } catch (_: SecurityException) {
                message.value = "No permission to write this file."
            } catch (_: IllegalStateException) {
                message.value = "The selected folder is unavailable."
            }
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val app = getApplication<Application>()
                ready.await()
                val encoded = store.encodeBackup(listening.value)
                app.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    out.write(encoded.toByteArray(Charsets.UTF_8))
                } ?: error("Unable to open backup destination")
            }
            message.value = if (result.isSuccess) "Backup exported." else "Couldn’t export backup."
        }
    }

    fun importBackup(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val app = getApplication<Application>()
                val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
                    val maxPlusOne = ListeningStore.MAX_BACKUP_BYTES + 1
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (out.size() < maxPlusOne) {
                        val read = input.read(buf, 0, minOf(buf.size, maxPlusOne - out.size()))
                        if (read < 0) break
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                } ?: error("Unable to read backup file.")
                if (bytes.size > ListeningStore.MAX_BACKUP_BYTES) {
                    error("That backup file is too large (limit 10 MB).")
                }
                store.decodeBackup(bytes.decodeToString(throwOnInvalidSequence = true)).getOrThrow()
            }
            val preview = result.getOrNull()
            if (preview == null) {
                val reason = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                    ?: "Couldn’t read that backup file."
                message.value = "$reason Existing data is unchanged."
                return@launch
            }
            pendingBackup.value = preview
        }
    }

    fun confirmRestoreBackup(preview: BackupPreview, expected: Listening) {
        if (!pendingBackup.compareAndSet(preview, null)) return
        // An imported preference must never enable submissions with this device’s credentials.
        val restored = preview.library.copy(listenBrainzEnabled = expected.listenBrainzEnabled,
            lastFmEnabled = expected.lastFmEnabled,
            sponsorBlockEnabled = expected.sponsorBlockEnabled,
            offlineMode = expected.offlineMode,
            smartOfflineCleanup = expected.smartOfflineCleanup,
            downloadStorageLimitMb = expected.downloadStorageLimitMb,
            wifiOnlyDownloads = expected.wifiOnlyDownloads,
            cachePermissionConfirmed = expected.cachePermissionConfirmed)
        change(
            edit = { if (it == expected) restored else throw StaleLibrary() },
            onSaved = {
                message.value = "Backup restored (${restored.playlists.size} playlists, ${restored.favourites.size} favourites)."
            },
        )
    }

    fun dismissRestoreBackup() {
        pendingBackup.value = null
    }

    fun exportDiagnostics(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val app = getApplication<AuraApp>()
                val report = app.dumpDiagnostics()
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(report.toByteArray(Charsets.UTF_8))
                } ?: error("Unable to open log destination")
            }
            message.value = if (result.isSuccess) "Diagnostic log exported." else "Couldn’t export diagnostic log."
        }
    }

    fun importHistory(uri: Uri) {
        if (listening.value.pauseHistory) {
            message.value = "Turn off Pause history before importing listening history."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val app = getApplication<AuraApp>()
                val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > HistoryImport.MAX_IMPORT_BYTES) error("File exceeds 20 MB import limit.")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: error("Unable to open history file.")
                val parsed = HistoryImport.parse(String(bytes, Charsets.UTF_8), uri.lastPathSegment.orEmpty()).getOrThrow()
                val inserted = historyStore.importRecords(parsed.records, discoveryMemory::recordPlays)
                parsed.format.label to inserted.size
            }
            result.onSuccess { (label, inserted) ->
                invalidateTaste()
                refreshStats()
                refreshForYou()
                message.value = "Imported $inserted plays from $label."
            }.onFailure { err ->
                message.value = err.message ?: "Couldn’t import listening history."
            }
        }
    }

    fun exportDiscoveryMetrics(uri: Uri) {
        if (listening.value.pauseHistory) {
            message.value = "Pause history is on — discovery metrics aren’t collected."
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val app = getApplication<AuraApp>()
                val now = System.currentTimeMillis()
                val events = historyStore.recentEvents(5_000L)
                val memory = discoveryMemory.all()
                val quality = recommendationStore.load().quality
                val report = DiscoveryMetrics.compute(events, memory, quality, now, paused = false, truncated = events.size >= 5_000)
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(report.exportJson().toByteArray(Charsets.UTF_8))
                } ?: error("Unable to open metrics destination")
            }
            message.value = if (result.isSuccess) "Discovery metrics exported." else "Couldn’t export discovery metrics."
        }
    }

    init {
        viewModelScope.launch {
            engine.state.map { if (it.videoMode && it.queueMode != QueueMode.Offline) it.current else null }
                .distinctUntilChanged()
                .collect { videoDeck.select(it) }
        }
        viewModelScope.launch {
            writes.withLock {
                try {
                    val loaded = ready.await()
                    applicationState.publishPreferences(loaded)
                    listening.value = loaded
                    if (!loaded.pauseHistory) updateSession(loaded.recent.firstOrNull() ?: loaded.favourites.firstOrNull())
                    applicationState.pauseHistory.value = loaded.pauseHistory
                    applicationState.skipIntros.value = loaded.sponsorBlockEnabled
                    val now = System.currentTimeMillis()
                    runCatching {
                        withContext(Dispatchers.IO) {
                            runCatching { discoveryMemory.backfillIfEmpty(historyStore, loaded, now) }
                            banditState = banditStore.load()
                            monthStats.value = historyStore.stats(now - HistoryStore.THIRTY_DAYS_MS, now)
                            allStats.value = historyStore.stats(0L, now)
                        }
                    }
                    refreshPicks()
                    refreshMixes()
                    engine.setSpeed(loaded.playbackSpeed)
                    engine.setPitch(loaded.playbackPitch)
                    applicationState.setAudioQuality(loaded.audioQuality, loaded.mobileAudioQuality)
                    engine.setSkipSilence(loaded.skipSilence)
                    engine.setLoudnessNormalization(loaded.loudnessNormalization)
                    applicationState.sound.legacy(loaded)
                    engine.setMediaCacheEnabled(loaded.mediaCacheEnabled && loaded.cachePermissionConfirmed)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    message.value = "Couldn’t open saved music. Your original files are safe."
                }
            }
            listener.value = withContext(Dispatchers.IO) {
                runCatching { listenerStore.load() }.getOrNull()
            }
            profileReady.value = true
            if (ready.isCompleted && !ready.isCancelled) {
                checkUpdates(automatic = true)
                loadHome(listening.value)
                viewModelScope.launch {
                    downloader.reconcile()
                    resumeBatches()
                    // Backfill a bounded number of existing app-owned files per launch, only when charging.
                    withContext(Dispatchers.IO) {
                        val battery = applicationState.getSystemService(android.os.BatteryManager::class.java)
                        val power = applicationState.getSystemService(PowerManager::class.java)
                        if (battery?.isCharging != true || power?.isPowerSaveMode == true) return@withContext
                        val analyzer = applicationState.acoustics
                        val root = applicationState.filesDir.resolve("downloads")
                        local.library.indexedTracks().asSequence().filter { it.isDownloadedLocal() && analyzer.getCached(it) == null }
                            .take(4).forEach { track ->
                                ensureActive()
                                if (battery.isCharging && !engine.state.value.playing) {
                                    val file = java.io.File(Uri.parse(track.id).path.orEmpty())
                                    if (isOwnedFile(root, file)) analyzer.analyzeFile(track, file)
                                }
                            }
                    }
                }
            }
            countVisit()
            refreshStats()
            refreshCacheSize()
            refreshDownloadsLabel()
            viewModelScope.launch(Dispatchers.IO) {
                scrobbleAuthStore.load()?.let { session ->
                    activeScrobbleToken = session.token
                    listenBrainzUser.value = session.username
                }
                lastFmAuthStore.load()?.let { creds ->
                    activeLastFmCreds = creds
                    lastFmConnected.value = true
                }
            }
            val playTracker = PlayTracker()
            var lastTrackKey: String? = null
            var lastElapsed = 0L
            var cachedHour = 0
            var cachedDayOfWeek = 0
            engine.state.collect { state ->
                val track = state.current
                val trackKey = track?.let { "${it.provider}:${it.id}" }
                val trackChanged = trackKey != lastTrackKey
                if (trackChanged || (track != null && state.elapsed < lastElapsed)) {
                    val cal = java.util.Calendar.getInstance()
                    cachedHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
                    cachedDayOfWeek = cal.get(java.util.Calendar.DAY_OF_WEEK)
                    lastTrackKey = trackKey
                }
                lastElapsed = state.elapsed
                if (trackChanged) {
                    pendingPlay?.let { old ->
                        if (!listening.value.pauseHistory) onSkipped(old.track)
                    }
                    pendingPlay = null
                }
                val actions = playTracker.onSnapshot(
                    PlaybackSnapshot(
                        track = track,
                        positionMs = state.elapsed,
                        durationMs = state.duration,
                        playing = state.playing,
                        buffering = state.buffering,
                        speed = listening.value.playbackSpeed,
                        nowMs = System.currentTimeMillis(),
                        hourOfDay = cachedHour,
                        dayOfWeek = cachedDayOfWeek,
                        pauseHistory = listening.value.pauseHistory,
                    )
                )
                for (action in actions) {
                    if (listening.value.pauseHistory) break
                    when (action) {
                        is PlayAction.MarkHeard -> change { it.heard(action.track) }
                        is PlayAction.InsertEvent -> {
                            withContext(Dispatchers.IO) {
                                historyStore.recordEvent(action.record)
                                val isPending = action.record.outcome.isSkip &&
                                    action.record.playTimeMs >= PlayTracker.ENGAGED_THRESHOLD_MS &&
                                    action.record.track.sameAs(track)
                                if (!isPending) runCatching {
                                    discoveryMemory.recordPlay(action.record.track, action.record.playedAtMs, action.record.outcome)
                                }
                            }
                            if (listening.value.pauseHistory) break
                            val event = action.record
                            val pending = event.outcome.isSkip && event.playTimeMs >= PlayTracker.ENGAGED_THRESHOLD_MS &&
                                event.track.sameAs(track)
                            if (pending) pendingPlay = event
                            if (event.outcome.isSkip && !pending) onSkipped(event.track)
                            else {
                                if (!pending) skippedThisSession.remove(recTrackKey(event.track))
                                invalidateTaste()
                                updateSession(event.track)
                            }
                            handleRecommendationOutcome(
                                action.record.track,
                                action.record.outcome,
                                action.record.isReplay,
                                fromInsert = true,
                                playTimeMs = action.record.playTimeMs,
                            )
                            if (!action.record.outcome.isSkip) {
                                refreshStats()
                                refreshCacheSize()
                            }
                        }
                        is PlayAction.UpdateEvent -> {
                            withContext(Dispatchers.IO) {
                                historyStore.updatePlayOutcome(
                                    track = action.track,
                                    playedAtMs = action.playedAtMs,
                                    playTimeMs = action.playTimeMs,
                                    outcome = action.outcome,
                                    isReplay = action.isReplay,
                                )
                                runCatching { discoveryMemory.recordPlay(action.track, action.playedAtMs, action.outcome) }
                            }
                            if (listening.value.pauseHistory) break
                            if (pendingPlay?.playedAtMs == action.playedAtMs) pendingPlay = null
                            if (action.outcome.isSkip) onSkipped(action.track)
                            else {
                                skippedThisSession.remove(recTrackKey(action.track))
                                invalidateTaste()
                                updateSession(action.track)
                            }
                            handleRecommendationOutcome(action.track, action.outcome, action.isReplay)
                            if (!action.outcome.isSkip) {
                                refreshStats()
                            }
                        }
                        is PlayAction.NotifyNowPlaying -> {
                            val token = activeScrobbleToken
                            val lfm = activeLastFmCreds
                            if (state.queueMode != QueueMode.Offline && !listening.value.offlineMode) {
                                if (!token.isNullOrBlank() && listening.value.listenBrainzEnabled) {
                                    viewModelScope.launch(Dispatchers.IO) {
                                        if (listening.value.canScrobble()) listenBrainz.submitNowPlaying(token, action.track)
                                    }
                                }
                                if (lfm != null && listening.value.lastFmEnabled) {
                                    viewModelScope.launch(Dispatchers.IO) {
                                        if (listening.value.canScrobbleLastFm()) lastFm.updateNowPlaying(lfm, action.track)
                                    }
                                }
                            }
                        }
                        is PlayAction.NotifyScrobble -> {
                            val token = activeScrobbleToken
                            if (state.queueMode != QueueMode.Offline && !token.isNullOrBlank() && listening.value.canScrobble()) {
                                viewModelScope.launch(Dispatchers.IO) {
                                    if (!listening.value.offlineMode && listening.value.canScrobble())
                                        listenBrainz.submitListen(token, action.track, action.listenedAtEpochSec)
                                }
                            }
                        }
                        is PlayAction.LastFmListen -> {
                            val creds = activeLastFmCreds
                            if (creds != null && state.queueMode != QueueMode.Offline && listening.value.canScrobbleLastFm()) {
                                viewModelScope.launch {
                                    if (listening.value.offlineMode || !listening.value.canScrobbleLastFm()) return@launch
                                    val accepted = lastFm.scrobble(creds, action.track, action.startedSec)
                                    if (creds == activeLastFmCreds) lastFmError.value =
                                        if (accepted) null else "Last.fm didn’t accept this listen. Check your session."
                                }
                            }
                        }
                        is PlayAction.TrackCompleted -> {
                            handleRecommendationOutcome(action.track, ListenOutcome.Substantial, false)
                            completedSincePicksRefresh++
                            if (state.queueMode != QueueMode.Offline &&
                                RecommendationEngine.needsTasteRefresh(picksRefreshedAtMs, System.currentTimeMillis(), completedSincePicksRefresh)) {
                                refreshPicks()
                            }
                        }
                    }
                }
                // Close after actions so a real skip on the outgoing track is still recorded.
                if (trackChanged) closeOpenRecommendationPlays(trackKey)
                if (trackKey != null && state.playing && !state.buffering && !listening.value.pauseHistory) {
                    val context = activeRecommendationContext(trackKey)
                    if (context != null && !context.started) {
                        val previous = state.queue.getOrNull(state.index - 1)?.let(::recTrackKey)
                        if (previous == context.previousKey) {
                            context.started = true
                            recordRecommendation(context.sectionId, RecommendationFeedbackKind.Play, null, good = true)
                        } else {
                            recommendationContexts.remove(trackKey)
                        }
                    }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cached = homeCache.load()
            if (cached != null && !listening.value.offlineMode && discovery.feed.value.tracks.isEmpty()) {
                discovery.feed.value = cached
            }
        }
        observeNowPlaying()
        observeLyricsTranslation()
        observeAutoplay()
        reloadAuth()
    }

    private fun observeAutoplay() {
        viewModelScope.launch {
            engine.state.collect { state ->
                if (!profileReady.value || !state.playing || state.buffering || state.error != null) return@collect
                if (state.queueMode != QueueMode.Standard) return@collect
                if (listening.value.offlineMode) return@collect
                if (listening.value.pauseHistory && state.current?.provider != youtube.name) return@collect
                val req = autoplay.maybeRequest(state, listening.value) ?: return@collect
                autoplayJob?.cancel()
                autoplayJob = launch {
                    try {
                        val seed = req.seedTrack
                        val recentEvents = if (listening.value.pauseHistory) emptyList() else withContext(Dispatchers.IO) {
                            val skipSinceMs = System.currentTimeMillis() - RecommendationEngine.WEEK_MS
                            runCatching {
                                historyStore.recentHistoryForRanking(
                                    skipSinceMs = skipSinceMs,
                                    positiveLimit = 200L,
                                    skipLimit = 200L,
                                )
                            }.getOrDefault(emptyList())
                        }
                        val listenNow = listening.value
                        val hour = currentHour()
                        val nowMs = System.currentTimeMillis()
                        val pending = pendingPlay
                        val (rankerState, artistGenres) = if (listenNow.pauseHistory) {
                            RecommendationTasteState() to emptyMap()
                        } else withContext(Dispatchers.IO) {
                            recommendationStore.load() to graphCache.allFreshGenres()
                        }
                        val snapshot = withContext(Dispatchers.Default) {
                            tasteSnapshotFor(listenNow, SessionPicks.settled(recentEvents, pending), nowMs, hour, artistGenres)
                                .copy(rotation = rankerState.rotation)
                        }
                        if (!autoplay.isCurrent(req, engine.state.value)) return@launch
                        var continuation: String? = null
                        val rawCandidates = when (seed.provider) {
                            youtube.name -> {
                                val current = engine.state.value
                                val cached = if (current.current?.sameAs(seed) == true) related.value else emptyList()
                                val recent = autoplay.recentKeys()
                                val excluded = skippedThisSession.toSet()
                                val token = autoplay.continuationFor(seed)
                                val start = android.os.SystemClock.elapsedRealtime()
                                val result = withContext(Dispatchers.Default) {
                                    selectRadioPage(seed, current.queue, listenNow, snapshot, recent, excluded, cached,
                                        token, isCurrent = { isActive && req.matches(engine.state.value) }) { next ->
                                        val remaining = 8_000L - (android.os.SystemClock.elapsedRealtime() - start)
                                        try {
                                            withTimeoutOrNull(minOf(remaining, 6_000L)) { youtube.radio(seed, next) }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (_: Exception) { null }
                                    }
                                } ?: return@launch
                                continuation = result.continuation
                                result.tracks
                            }
                            else -> withContext(Dispatchers.IO) {
                                val relatedArtist = LocalCooccurrenceGraph
                                    .relatedArtistsForTrack(seed, listening.value, recentEvents, limit = 1)
                                    .firstOrNull()
                                    ?: seed.artist.name.takeIf { RecommendationEngine.isHideableArtist(it) }
                                if (!listening.value.pauseHistory && relatedArtist != null) {
                                    withTimeoutOrNull(8_000L) { catalogue.load("$relatedArtist songs") }?.tracks.orEmpty()
                                } else emptyList()
                            }
                        }
                        if (!autoplay.isCurrent(req, engine.state.value)) return@launch
                        lastTasteSnapshot = snapshot
                        val vibeRequest = SectionRequest(
                            kind = SmartSection.ContinueTheVibe,
                            key = SmartSection.ContinueTheVibe.id,
                            title = SmartSection.ContinueTheVibe.title,
                            subtitle = SmartSection.ContinueTheVibe.subtitle,
                            seeds = listOf(seed),
                        )
                        val queue = engine.state.value.queue
                        val ranked = withContext(Dispatchers.Default) {
                            val queued = queue.mapTo(hashSetOf<String>(), ::recTrackKey)
                            val eligible = rawCandidates.filter {
                                it.hasPlaybackSource() && recTrackKey(it) !in queued &&
                                    !SimilarQueueBuilder.isSameSongVariant(seed, it)
                            }
                            SmartSectionPlanner.rank(
                                request = vibeRequest,
                                candidates = eligible,
                                snapshot = snapshot,
                                listening = listenNow,
                                nowMs = nowMs,
                                hourOfDay = hour,
                                ranker = OnDeviceRanker.fromState(rankerState.ranker),
                                limit = 20,
                                quality = rankerState.quality,
                            )
                        }
                        if (!autoplay.isCurrent(req, engine.state.value)) return@launch
                        if (seed.provider == youtube.name && !listenNow.pauseHistory) autoplay.saveContinuation(seed, continuation)
                        val accepted = autoplay.acceptResults(
                            request = req,
                            currentPlayback = engine.state.value,
                            candidates = ranked.map { it.track }.filterNot { recTrackKey(it) in skippedThisSession },
                            listening = listening.value,
                            recentEvents = SessionPicks.settled(recentEvents, pending),
                            nowMs = nowMs,
                            rotation = rankerState.rotation,
                        )
                        var previous = engine.state.value.queue.lastOrNull()?.let(::recTrackKey)
                        for (track in accepted) {
                            if (!listenNow.pauseHistory) {
                                registerRecommendationContext(
                                    recTrackKey(track),
                                    RecommendationPlayContext(
                                        sectionId = SmartSection.ContinueTheVibe.id,
                                        features = RankerFeatures.extract(track, snapshot, listenNow, hour),
                                        atMs = nowMs,
                                        previousKey = previous,
                                    ),
                                )
                            }
                            engine.append(track)
                            previous = recTrackKey(track)
                        }
                        rememberRotation(accepted, queued = true)
                    } catch (cancel: CancellationException) {
                        autoplay.onRequestFailed(req)
                        throw cancel
                    } catch (_: Exception) {
                        autoplay.onRequestFailed(req)
                    }
                }
            }
        }
    }

    private fun observeNowPlaying() {
        viewModelScope.launch {
            engine.state
                .combine(listening) { state, prefs ->
                    state.current?.let { track -> Triple(recTrackKey(track), state.queueMode, prefs.offlineMode) }
                }
                .distinctUntilChanged()
                .collect {
                    lyricJob?.cancel()
                    relatedJob?.cancel()
                    lyricsTranslation.value = null
                    lyrics.value = null
                    related.value = emptyList()
                    lyricsLoading.value = false
                    val track = engine.state.value.current ?: return@collect
                    val offline = listening.value.offlineMode || engine.state.value.queueMode == QueueMode.Offline
                    val target = if (track.durationMs > 0) track else {
                        track.copy(durationMs = engine.state.value.duration)
                    }
                    lyricsLoading.value = true
                    lyricJob = launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                if (offline) lyricsClient.cachedFor(target) else lyricsClient.forTrack(target)
                            }
                            lyrics.value = result
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                        } finally {
                            if (isActive) lyricsLoading.value = false
                        }
                    }
                    if (!offline && track.provider == youtube.name) {
                        relatedJob = launch {
                            val result = try {
                                withContext(Dispatchers.IO) { youtube.related(track) }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                emptyList()
                            }
                            if (engine.state.value.current?.sameAs(track) == true) {
                                related.value = result
                                if (sessionSeed?.sameAs(track) == true) updateSession()
                            }
                        }
                    }
                }
        }
    }

    fun retryLyricsTranslation() {
        forcedTranslationRetry = true
        lyricsTranslationAttempt.value++
    }

    private fun observeLyricsTranslation() {
        viewModelScope.launch {
            val visible = combine(translationForeground, translationVisible) { active, requested ->
                active && requested
            }.distinctUntilChanged()
            val target = combine(listening.map { it.lyricsTranslationLanguage }.distinctUntilChanged(),
                allowedTarget) { language, grant -> language to (language == grant) }
            combine(target, lyrics, visible, lyricsTranslationAttempt) { selected, lines, shown, attempt ->
                Triple(selected, lines.takeIf { shown }, attempt)
            }.collectLatest { (selected, currentLyrics, _) ->
                val (language, approved) = selected
                if (language == null || currentLyrics == null || currentLyrics.lines.isEmpty()) {
                    lyricsTranslation.value = null
                    lyricsTranslating.value = false
                    return@collectLatest
                }
                if (!approved) {
                    lyricsTranslation.value = LyricsTranslationResult.PermissionRequired
                    lyricsTranslating.value = false
                    return@collectLatest
                }
                val options = translationOptions.value
                val lineTexts = currentLyrics.lines.map { it.text }
                val force = forcedTranslationRetry
                forcedTranslationRetry = false
                lyricsTranslation.value = null
                lyricsTranslating.value = true
                try {
                    val result = withContext(Dispatchers.IO) {
                        val offline = listening.value.offlineMode || engine.state.value.queueMode == QueueMode.Offline
                        val key = if (!offline && options.provider == TranslationProvider.DeepL) deepLKey() else null
                        lyricsTranslator.translate(lineTexts, language, force = force, options = options, deepLKey = key,
                            cacheOnly = offline)
                    }
                    lyricsTranslation.value = result
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    lyricsTranslation.value = LyricsTranslationResult.Unavailable
                } finally {
                    if (coroutineContext.isActive) lyricsTranslating.value = false
                }
            }
        }
    }

    inner class Browser {
        val feed = MutableStateFlow(Feed())
        var started = false
            private set
        private var searching: Job? = null
        private var albumLookup: Track? = null
        private val collectionParents = ArrayDeque<Feed>()
        private val opened get() = feed.value.collection

        fun localSearch(query: String) {
            showLocal(Feed(query, source = "Device", loading = true))
            val saved = listening.value
            searching = viewModelScope.launch {
                val page = withContext(Dispatchers.IO) {
                    val checked = HashMap<String, Boolean>()
                    fun available(track: Track): Boolean = checked.getOrPut(downloadKey(track)) { readableOffline(track) }
                    val lists = saved.playlists.map { it.copy(tracks = it.tracks.filter(::available)) }
                        .filter { it.tracks.isNotEmpty() }
                    val pool = local.library.indexedTracks() + saved.favourites + saved.recent + lists.flatMap { it.tracks }
                    OfflineLibrarySearch.search(query, pool.filter(::available), lists)
                }
                if (listening.value.offlineMode) feed.value = Feed(query, source = "Device", tracks = page.tracks,
                    collections = page.collections, notice = if (page.tracks.isEmpty()) "No saved audio found." else "Offline")
            }
        }

        fun showLocal(value: Feed) {
            searching?.cancel()
            started = true
            feed.value = value
        }

        fun page(snapshot: Feed) = BrowsePage(snapshot, ::moreResults, ::openCollection, ::closeCollection, ::retry, ::openArtistByName, ::openAlbum)

        private fun retry() {
            val item = opened
            when {
                item == null -> search(feed.value.query)
                item.url.isBlank() && item.kind == CollectionKind.Album -> {
                    val track = albumLookup
                    if (track != null) openAlbum(track) else openCollection(item)
                }
                item.url.isBlank() && item.kind == CollectionKind.Artist -> openArtistByName(item.title)
                else -> openCollection(item)
            }
        }

        /** Resolves an artist by name and opens their dedicated artist page directly. */
        fun openArtistByName(name: String) {
            val clean = name.trim()
            if (clean.isEmpty()) return
            searching?.cancel()
            val current = feed.value
            val placeholder = MusicCollection(
                id = "",
                provider = "",
                kind = CollectionKind.Artist,
                title = clean,
                subtitle = "Artist",
                artwork = null,
                url = "",
            )
            if (current.heading == null || current.collection != placeholder) {
                collectionParents.addLast(current)
            }
            feed.value = current.copy(
                heading = clean,
                collection = placeholder,
                tracks = emptyList(),
                collections = emptyList(),
                next = emptyMap(),
                notice = null,
                loading = true,
            )
            searching = viewModelScope.launch {
                val found = withContext(Dispatchers.IO) { catalogue.findArtist(clean) }
                if (found == null) {
                    feed.value = feed.value.copy(
                        loading = false,
                        notice = "Couldn’t find an artist page for “$clean”.",
                    )
                    return@launch
                }
                feed.value = feed.value.copy(collection = found, heading = found.title, loading = true, notice = null)
                val page = withContext(Dispatchers.IO) { catalogue.open(found, null) }
                feed.value = page.copy(query = current.query, filter = current.filter, source = current.source)
            }
        }

        /** Opens the album page for [track] from local files or from the provider catalogue. */
        fun openAlbum(track: Track) {
            val album = track.album ?: return
            val title = album.title.trim().ifBlank { return }
            val artist = track.artist.name.trim()
            searching?.cancel()
            val current = feed.value
            val localAlbum = track.provider == local.library.name
            val placeholder = MusicCollection(
                id = "album:${track.provider}:${title.lowercase()}|${artist.lowercase()}",
                provider = track.provider,
                kind = CollectionKind.Album,
                title = title,
                subtitle = artist,
                artwork = album.artwork ?: track.artwork,
                url = "",
            )
            if (current.heading == null || current.collection != placeholder) collectionParents.addLast(current)
            feed.value = current.copy(
                heading = title,
                collection = placeholder,
                tracks = emptyList(),
                collections = emptyList(),
                next = emptyMap(),
                notice = null,
                loading = true,
            )
            albumLookup = track
            searching = viewModelScope.launch {
                if (localAlbum) {
                    val matched = withContext(Dispatchers.IO) {
                        runCatching {
                            (library.value.tracks + local.library.indexedTracks())
                                .filter { it.provider == local.library.name }
                                .filter {
                                    it.album?.title?.trim()?.equals(title, ignoreCase = true) == true &&
                                        it.artist.name.trim().equals(artist, ignoreCase = true)
                                }
                                .distinctBy { it.provider to it.id }
                        }.getOrDefault(emptyList()).ifEmpty { listOf(track) }
                    }
                    val latest = feed.value
                    if (latest.collection != placeholder) return@launch
                    feed.value = latest.copy(
                        collection = placeholder.copy(trackCount = matched.size.toLong()),
                        tracks = matched,
                        loading = false,
                        notice = null,
                    )
                    return@launch
                }
                val found = withContext(Dispatchers.IO) {
                    catalogue.findAlbum(title, artist, preferredProvider = track.provider)
                }
                val latest = feed.value
                if (latest.collection != placeholder) return@launch
                if (found == null) {
                    feed.value = latest.copy(
                        loading = false,
                        notice = "Couldn’t find an album page for “$title”.",
                    )
                    return@launch
                }
                feed.value = latest.copy(collection = found, heading = found.title, loading = true, notice = null)
                val page = withContext(Dispatchers.IO) { catalogue.open(found, null) }
                if (feed.value.collection != found) return@launch
                feed.value = page.copy(query = current.query, filter = current.filter, source = current.source)
            }
        }

        fun search(query: String) = find(query, null, feed.value.source, feed.value.filter)

        fun selectSource(source: String?) {
            find(feed.value.query, null, source, if (source == local.library.name) SearchFilter.Songs else feed.value.filter)
        }

        fun selectFilter(filter: SearchFilter) {
            find(feed.value.query, null, feed.value.source, filter)
        }

        fun moreResults() {
            val current = feed.value
            if (current.loading) return
            val item = opened
            if (item != null) {
                if (current.next.isEmpty()) return
                searching?.cancel()
                feed.value = current.copy(loading = true)
                searching = viewModelScope.launch {
                    val page = withContext(Dispatchers.IO) { catalogue.open(item, current) }
                    feed.value = page.copy(query = current.query, filter = current.filter, source = current.source)
                }
                return
            }
            if (current.next.isNotEmpty()) find(current.query, current, current.source, current.filter)
        }

        fun openCollection(item: MusicCollection) {
            if (listening.value.offlineMode) {
                val list = listening.value.playlists.firstOrNull { item.provider == "Device" && it.name == item.id }
                if (list == null) { message.value = "This collection needs a connection."; return }
                collectionParents.addLast(feed.value)
                showLocal(Feed(feed.value.query, heading = list.name, collection = item, loading = true))
                searching = viewModelScope.launch {
                    val playable = withContext(Dispatchers.IO) { list.tracks.filter(::readableOffline) }
                    feed.value = feed.value.copy(tracks = playable, loading = false)
                }
                return
            }
            searching?.cancel()
            val current = feed.value
            if (current.collection != item) collectionParents.addLast(current)
            feed.value = current.copy(
                heading = item.title, collection = item, tracks = emptyList(), collections = emptyList(),
                next = emptyMap(), notice = null, loading = true,
            )
            searching = viewModelScope.launch {
                val page = withContext(Dispatchers.IO) { catalogue.open(item, null) }
                feed.value = page.copy(query = current.query, filter = current.filter, source = current.source)
            }
        }

        fun closeCollection() {
            searching?.cancel()
            val parent = collectionParents.removeLastOrNull()
            if (parent == null || parent.loading && parent.collection == null) {
                find(feed.value.query, null, feed.value.source, feed.value.filter)
            } else {
                feed.value = parent.copy(loading = false)
                if (parent.loading) openCollection(requireNotNull(parent.collection))
            }
        }

        private fun find(query: String, previous: Feed?, source: String?, filter: SearchFilter) {
            if (listening.value.offlineMode) return localSearch(query)
            started = true
            collectionParents.clear()
            searching?.cancel()
            if (this === results && query.isBlank() && source == null) {
                feed.value = Feed(query, filter = filter)
                return
            }
            feed.value = (previous ?: Feed(query, filter = filter, source = source)).copy(loading = true)
            searching = viewModelScope.launch {
                if (query.isNotBlank() && previous == null) delay(350)
                val loaded = withContext(Dispatchers.IO) {
                    catalogue.load(query, previous, source, filter) { partial ->
                        withContext(Dispatchers.Main.immediate) { feed.value = partial }
                    }
                }
                feed.value = loaded
                if (this@Browser === discovery && query.isBlank() && source == null && filter == SearchFilter.Songs && loaded.tracks.isNotEmpty()) {
                    withContext(Dispatchers.IO) { homeCache.save(loaded) }
                }
            }
        }
    }

    fun refresh() {
        applicationState.libraryRevision.value++
        load(0)
        val current = results.feed.value
        if (current.heading == null && (current.source == local.library.name || (current.source == null && current.query.isNotBlank()))) {
            search(current.query)
        }
    }

    fun more() { library.value.next?.let(::load) }

    private fun load(offset: Int) {
        loading?.cancel()
        loading = viewModelScope.launch {
            val page = withContext(Dispatchers.IO) { local.library.browse("", offset, SearchFilter.Songs) }
            library.value = if (offset == 0) page else page.copy(tracks = library.value.tracks + page.tracks)
        }
    }

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) { uris.count { !local.add(it) } }
            if (failed > 0) message.value = "Couldn’t import $failed audio file(s). Check format and file access."
            refresh()
        }
    }

    fun forget(track: Track) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { local.forget(track.id) }
            change { it.remove(track) }
            refresh()
        }
    }

    override fun onCleared() {
        stopWatchingTransfers()
        stopRemote()
        moodJob?.cancel()
        mixesJob?.cancel()
        warmGraphJob?.cancel()
        autoplayJob?.cancel()
        videoDeck.release()
        spotifyLoginJob?.cancel()
        pendingSpotifyCode?.cancel()
        lyricJob?.cancel()
        relatedJob?.cancel()
        engine.close()
    }
}
