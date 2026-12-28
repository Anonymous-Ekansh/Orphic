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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.aura.core.*
import org.aura.ui.Orphic
import org.aura.ui.BrowsePage
import org.aura.ui.ImportSheetState
import org.aura.ui.OrphicOpening
import org.aura.ui.PendingImportConflict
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
        setContent {
            val picker = rememberLauncherForActivityResult(OpenMultipleDocuments(), model::add)
            val backupExporter = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
                if (uri != null) model.exportBackup(uri)
            }
            val backupImporter = rememberLauncherForActivityResult(OpenDocument()) { uri ->
                if (uri != null) model.importBackup(uri)
            }
            val logExporter = rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
                if (uri != null) model.exportDiagnostics(uri)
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
            val lbUser by model.listenBrainzUser.collectAsStateWithLifecycle()
            val lbBusy by model.listenBrainzBusy.collectAsStateWithLifecycle()
            val lbError by model.listenBrainzError.collectAsStateWithLifecycle()
            val update by model.update.collectAsStateWithLifecycle()
            val updateLabel by model.updateLabel.collectAsStateWithLifecycle()
            val home by model.discovery.feed.collectAsStateWithLifecycle()
            val results by model.results.feed.collectAsStateWithLifecycle()
            val library by model.library.collectAsStateWithLifecycle()
            val message by model.message.collectAsStateWithLifecycle()
            val lyrics by model.lyrics.collectAsStateWithLifecycle()
            val lyricsLoading by model.lyricsLoading.collectAsStateWithLifecycle()
            val related by model.related.collectAsStateWithLifecycle()
            val profileReady by model.profileReady.collectAsStateWithLifecycle()
            val picks by model.picks.collectAsStateWithLifecycle()
            val pickReasons by model.pickReasons.collectAsStateWithLifecycle()
            val dailyMixes by model.dailyMixes.collectAsStateWithLifecycle()
            val mixes by model.mixes.collectAsStateWithLifecycle()
            val selectedMood by model.selectedMood.collectAsStateWithLifecycle()
            val moodFeed by model.moodFeed.collectAsStateWithLifecycle()
            val listening by model.listening.collectAsStateWithLifecycle()
            val sleepTimer by model.sleepTimer.collectAsStateWithLifecycle()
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
                { picker.launch(arrayOf("audio/*")) }, model::forget, model::more,
                lyrics, lyricsLoading, related,
                message, { model.message.value = null },
                listener = model.listener.collectAsStateWithLifecycle().value,
                cloudAvailable = model.cloudAvailable,
                savingListener = model.savingListener.collectAsStateWithLifecycle().value,
                listenerError = model.listenerError.collectAsStateWithLifecycle().value,
                saveListener = model::saveListener,
                picks = picks, retryPicks = model::refreshPicks,
                pickReasons = pickReasons,
                dailyMixes = dailyMixes,
                mixes = mixes,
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
                exportBackup = { backupExporter.launch("orphic-backup.json") },
                importBackup = { backupImporter.launch(arrayOf("application/json", "text/*")) },
                exportDiagnostics = { logExporter.launch("orphic-diagnostics.txt") },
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
                isTrackDownloaded = model::isTrackDownloaded,
                onDownloadTrack = model::downloadTrack,
                onRemoveDownload = model::removeDownload,
                onClearDownloadError = model::clearDownloadError,
                listenBrainzUser = lbUser,
                listenBrainzBusy = lbBusy,
                listenBrainzError = lbError,
                onConnectListenBrainz = model::connectListenBrainz,
                onDisconnectListenBrainz = model::disconnectListenBrainz,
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
    private val youtube by inject<YouTubeProvider>()
    private val spotify by inject<SpotifyProvider>()
    private val homeCache by inject<HomeFeedCache>()
    private val historyStore by inject<HistoryStore>()
    private val authStore by inject<AuthStore>()
    private val ytLibrary by inject<YouTubeLibraryClient>()
    private val spotifyAuthStore by inject<SpotifyAuthStore>()
    private val spotifyConnect by inject<SpotifyConnectClient>()
    private val scrobbleAuthStore by inject<ScrobbleAuthStore>()
    private val listenBrainz by inject<ListenBrainzClient>()
    private val graphCache by inject<GraphCache>()
    private val banditStore by inject<BanditStore>()
    private val wikidataClient by inject<WikidataMbidClient>()
    private val lbLabsClient by inject<ListenBrainzLabsClient>()
    private val updateChecker by inject<UpdateChecker>()
    private val listenerStore by inject<ListenerProfileStore>()
    private val firebaseListeners by inject<FirebaseListeners>()
    val cloudAvailable get() = firebaseListeners.available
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
    val listenBrainzUser = MutableStateFlow<String?>(null)
    val listenBrainzBusy = MutableStateFlow(false)
    val listenBrainzError = MutableStateFlow<String?>(null)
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
        viewModelScope.launch(Dispatchers.IO) {
            getApplication<AuraApp>().clearMediaCache()
            refreshCacheSize()
            message.value = "Cleared cached audio."
        }
    }

    fun refreshDownloadsLabel() {
        viewModelScope.launch(Dispatchers.IO) {
            downloadsLabel.value = downloader.storageSummary()
        }
    }

    fun isTrackDownloaded(track: Track): Boolean = downloader.isDownloaded(track)

    fun clearDownloadError(key: String) = downloader.clearFailed(key)

    fun downloadTrack(track: Track) {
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

    fun removeDownload(track: Track) {
        viewModelScope.launch {
            downloader.remove(track)
            refresh()
            refreshDownloadsLabel()
            message.value = "Removed offline download."
        }
    }

    fun clearDownloads() {
        viewModelScope.launch {
            val removed = downloader.clearAll()
            refresh()
            refreshDownloadsLabel()
            message.value = if (removed > 0) "Cleared $removed offline download(s)." else "No offline downloads to clear."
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

    fun dismissUpdate() {
        // Dismiss for this visit only so users are prompted again on the next app open.
        update.value = null
    }

    fun enterForeground() {
        if (foreground) return
        foreground = true
        if (profileReady.value) {
            syncListener()
            checkUpdates(automatic = true)
            if (RecommendationEngine.needsTasteRefresh(picksRefreshedAtMs, System.currentTimeMillis(), completedSincePicksRefresh)) {
                refreshPicks()
            }
        }
    }

    fun leaveForeground() {
        foreground = false
    }

    fun saveListener(name: String, nickname: String?, sync: Boolean) {
        if (listener.value != null || savingListener.value || !ListenerProfile.validName(name)) return
        val cleanNick = nickname?.trim()?.take(ListenerProfile.MAX_LENGTH)?.ifEmpty { null }
        val profile = ListenerProfile(name.trim(), sync && cloudAvailable, cleanNick)
        savingListener.value = true
        listenerError.value = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { listenerStore.save(profile) }
                listener.value = profile
                syncListener()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                listenerError.value = "Couldn’t save your name on this device. Please try again."
            } finally {
                savingListener.value = false
            }
        }
    }

    private fun syncListener() {
        val profile = listener.value?.takeIf { it.sync } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                withTimeoutOrNull(30_000) { firebaseListeners.opened(profile, version) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // First sign-in requires a connection. Retry on the next foreground visit.
                android.util.Log.w("Orphic", "Listener sync deferred")
            }
        }
    }

    fun checkUpdates(automatic: Boolean = false) {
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
        }
    }

    fun clearStats() {
        viewModelScope.launch(Dispatchers.IO) {
            historyStore.clear()
            banditStore.clear()
            banditState = BanditState()
            lastShownArms.clear()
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
        commitImportedPlaylist(pending.title, pending.incoming, mode, pending.source, pending.sourceId)
    }

    private fun handleImportedTracks(title: String, tracks: List<Track>, source: String? = null, sourceId: String? = null) {
        if (tracks.isEmpty()) {
            importState.value = importState.value.copy(busy = false, error = "No importable tracks were found.")
            return
        }
        val cleanName = PlaylistImportMerger.cleanTitle(title)
        val exists = listening.value.playlists.any { it.name.equals(cleanName, ignoreCase = true) }
        if (exists) {
            importState.value = importState.value.copy(
                busy = false,
                error = null,
                pendingConflict = PendingImportConflict(cleanName, tracks.size, tracks, source, sourceId),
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
    ) {
        var resultName = PlaylistImportMerger.cleanTitle(title)
        var resultCount = tracks.size
        change { current ->
            val (next, saved) = PlaylistImportMerger.apply(current, title, tracks, mode, source, sourceId)
            resultName = saved.name
            resultCount = saved.tracks.size
            next
        }
        message.value = "Imported “$resultName” ($resultCount tracks)."
        importState.value = importState.value.copy(status = "Imported “$resultName” ($resultCount tracks).", error = null)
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
                        val loaded = LinkedHashMap<String, Track>()
                        var offset: Int? = 0
                        var pages = 0
                        while (offset != null && pages < 20 && loaded.size < PlaylistImportMerger.MAX_IMPORT_TRACKS) {
                            val page = spotify.collection(collection, offset)
                            page.tracks.forEach { loaded.putIfAbsent(it.id, it) }
                            offset = page.next
                            pages++
                        }
                        loaded.values.toList()
                    }
                    "YouTubeLink" -> withContext(Dispatchers.IO) {
                        val collection = MusicCollection(srcId, youtube.name, CollectionKind.Playlist, playlist.name, url = srcId)
                        val loaded = LinkedHashMap<String, Track>()
                        var offset: Int? = 0
                        var pages = 0
                        while (offset != null && pages < 10 && loaded.size < PlaylistImportMerger.MAX_IMPORT_TRACKS) {
                            val page = youtube.collection(collection, offset)
                            page.tracks.forEach { loaded.putIfAbsent(it.id, it) }
                            offset = page.next
                            pages++
                        }
                        loaded.values.toList()
                    }
                    else -> emptyList()
                }
                if (tracks.isEmpty()) {
                    message.value = "No tracks returned while syncing “${playlist.name}”."
                    return@launch
                }
                commitImportedPlaylist(playlist.name, tracks, PlaylistMergeMode.Merge, src, srcId)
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
                            val loaded = LinkedHashMap<String, Track>()
                            var offset: Int? = 0
                            var pages = 0
                            while (offset != null && pages < 20 && loaded.size < PlaylistImportMerger.MAX_IMPORT_TRACKS) {
                                val page = spotify.collection(collection, offset)
                                page.tracks.forEach { loaded.putIfAbsent(it.id, it) }
                                offset = page.next
                                pages++
                            }
                            val title = if (parsed.kind == CollectionKind.Album) {
                                loaded.values.firstOrNull()?.album?.title ?: "Spotify album"
                            } else {
                                spotify.playlistTitle(parsed.canonicalUrl) ?: "Spotify playlist"
                            }
                            title to loaded.values.toList()
                        }
                        RemotePlaylistSource.YouTubeMusic -> {
                            val collection = MusicCollection(
                                id = parsed.id,
                                provider = youtube.name,
                                kind = CollectionKind.Playlist,
                                title = "YouTube playlist",
                                url = parsed.canonicalUrl,
                            )
                            val loaded = LinkedHashMap<String, Track>()
                            var offset: Int? = 0
                            var pages = 0
                            while (offset != null && pages < 10 && loaded.size < PlaylistImportMerger.MAX_IMPORT_TRACKS) {
                                val page = youtube.collection(collection, offset)
                                page.tracks.forEach { loaded.putIfAbsent(it.id, it) }
                                offset = page.next
                                pages++
                            }
                            "YouTube playlist" to loaded.values.toList()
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
    fun search(query: String) = results.search(query)
    val library = MutableStateFlow(Page(emptyList()))
    val message = MutableStateFlow<String?>(null)
    val lyrics = MutableStateFlow<Lyrics?>(null)
    val lyricsLoading = MutableStateFlow(false)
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
    private val lastShownArms = java.util.concurrent.ConcurrentHashMap<String, BanditArm>()
    private var picksJob: Job? = null
    private var warmGraphJob: Job? = null
    private var autoplayJob: Job? = null
    private val autoplay = AutoplayCoordinator()
    private var picksRefreshedAtMs = 0L
    private var completedSincePicksRefresh = 0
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
            val recentEvents = withContext(Dispatchers.IO) {
                runCatching {
                    historyStore.recentHistoryForRanking(skipSinceMs = nowMs - RecommendationEngine.WEEK_MS)
                }.getOrDefault(emptyList())
            }
            val artistGenres = withContext(Dispatchers.IO) { graphCache.allFreshGenres() }
            val stats = allStats.value
            val ranked = RecommendationEngine.rank(
                candidates = combined,
                listening = listening.value,
                topArtists = stats.topArtists,
                topTracks = stats.topTracks,
                forgotten = stats.forgotten,
                recentEvents = recentEvents,
                nowMs = nowMs,
                limit = 24,
                maxPerArtist = 2,
            ).let { list ->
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
        val stats = allStats.value
        val queries = RecommendationEngine.remixQueries(
            listening = listening.value,
            topArtists = stats.topArtists,
            topTracks = stats.topTracks,
        )
        mixes.value = Feed(queries.first(), loading = true)
        mixesJob = viewModelScope.launch {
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
                if (found.size >= 12) break
            }
            mixes.value = Feed(queries.first(), tracks = found.values.take(12))
        }
    }

    fun refreshPicks() {
        picksJob?.cancel()
        val nowMs = System.currentTimeMillis()
        val currentHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val snapshotListening = listening.value
        val stats = allStats.value
        picksJob = viewModelScope.launch {
            val recentEvents = withContext(Dispatchers.IO) {
                runCatching {
                    historyStore.recentHistoryForRanking(skipSinceMs = nowMs - RecommendationEngine.WEEK_MS)
                }.getOrDefault(emptyList())
            }
            val seeds = RecommendationEngine.selectTasteSeeds(
                records = recentEvents,
                listening = snapshotListening,
                nowMs = nowMs,
                currentHour = currentHour,
            )
            val orderedSeeds = seeds.ordered()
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
            val seedTracks = orderedSeeds.filter { it.provider == youtube.name }.take(2)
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

            // Fast path (strictly bounded: <=2 YT radio + <=1 Spotify neighborhood cold + <=2 unseen queries if sparse).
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

            // Collect offline local co-occurrence edges + cached ListenBrainz Labs edges + Spotify related artists.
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

            // Fill with at most 2 high-consensus unseen artist queries (or style/seed queries) only when sparse.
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

            val artistGenres = withContext(Dispatchers.IO) { graphCache.allFreshGenres() }
            val currentListening = listening.value
            val (tasteProfile, _) = RecommendationEngine.buildProfile(
                listening = currentListening,
                topArtists = stats.topArtists,
                topTracks = stats.topTracks,
                forgotten = stats.forgotten,
                recentEvents = recentEvents,
                nowMs = System.currentTimeMillis(),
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
            val session = TasteProfileV3.buildSessionContext(
                recentEvents = recentEvents,
                artistGenres = artistGenres,
                listening = currentListening,
                nowMs = System.currentTimeMillis(),
                currentHour = currentHour,
            )
            val ranked = CalibratedReranker.rank(
                candidates = candidatePool,
                listening = currentListening,
                artistGenres = artistGenres,
                clusters = clusters,
                session = session,
                banditState = banditState,
                topArtists = stats.topArtists,
                topTracks = stats.topTracks,
                forgotten = stats.forgotten,
                recentEvents = recentEvents,
                nowMs = System.currentTimeMillis(),
                limit = 16,
                maxPerArtist = 2,
                seed = System.currentTimeMillis() / (15L * 60L * 1000L),
            )
            for (rec in ranked) {
                val pk = RecommendationEngine.primaryArtistKey(rec.track.artist.name)
                val genres = artistGenres[pk].orEmpty()
                val bucket = TasteProfileV3.clusterBucketFor(rec.track, genres, clusters)
                val isDiscovery = tasteProfile.scoreArtist(rec.track.artist.name) <= 0.0
                lastShownArms[RecommendationEngine.trackKey(rec.track)] = BanditArm(bucket, rec.source, isDiscovery)
            }
            val builtMixes = TasteProfileV3.buildDailyMixes(
                clusters = clusters,
                candidates = candidatePool,
                artistGenres = artistGenres,
                listening = currentListening,
            )
            val notice = loadNotice.takeIf { ranked.isEmpty() }
            picksRefreshedAtMs = System.currentTimeMillis()
            completedSincePicksRefresh = 0
            pickReasons.value = ranked
            dailyMixes.value = builtMixes
            picks.value = Feed(
                query = primary,
                heading = heading,
                tracks = ranked.map { it.track },
                notice = notice,
                loading = false,
            )

            // Non-blocking background warm-up: resolve at most 1 uncached seed artist via Wikidata P434/P136 -> ListenBrainz Labs.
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
                val edges = lbLabsClient.similarArtists(mbid, target, limit = 20)
                // Cache empty lists too so artists with no LB Labs data don't starve later seeds.
                graphCache.putSimilarEdges(key, edges)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
        }
    }

    val sleepTimer = MutableStateFlow(SleepTimer.Off)
    private var sleepJob: Job? = null
    private val ready = viewModelScope.async(Dispatchers.IO) { store.read() }

    fun setSleepTimer(timer: SleepTimer) {
        sleepJob?.cancel()
        sleepTimer.value = timer
        when {
            timer == SleepTimer.Off -> Unit
            timer == SleepTimer.EndOfTrack -> {
                val startKey = engine.state.value.current?.let { it.provider + ":" + it.id } ?: return
                sleepJob = viewModelScope.launch {
                    engine.state.map { it.current?.let { t -> t.provider + ":" + t.id } }
                        .distinctUntilChanged()
                        .collect { key ->
                            if (key != startKey) {
                                engine.pause()
                                sleepTimer.value = SleepTimer.Off
                                cancel()
                            }
                        }
                }
            }
            else -> {
                val mins = timer.minutes ?: return
                sleepJob = viewModelScope.launch {
                    delay(mins * 60_000L)
                    engine.pause()
                    sleepTimer.value = SleepTimer.Off
                }
            }
        }
    }

    fun change(edit: (Listening) -> Listening) {
        viewModelScope.launch {
            writes.withLock {
                try {
                    ready.await()
                    val previous = listening.value
                    val updated = edit(previous)
                    if (updated != previous) {
                        withContext(Dispatchers.IO) { store.write(updated) }
                        listening.value = updated
                        if (updated.discoveryQuery() != previous.discoveryQuery() || updated.pauseHistory != previous.pauseHistory) {
                            refreshPicks()
                        }
                        if (updated.playbackSpeed != previous.playbackSpeed) engine.setSpeed(updated.playbackSpeed)
                        if (updated.playbackPitch != previous.playbackPitch) engine.setPitch(updated.playbackPitch)
                        if (updated.audioQuality != previous.audioQuality) youtube.audioQuality = updated.audioQuality
                        if (updated.skipSilence != previous.skipSilence) engine.setSkipSilence(updated.skipSilence)
                        if (updated.loudnessNormalization != previous.loudnessNormalization) {
                            engine.setLoudnessNormalization(updated.loudnessNormalization)
                        }
                        if (updated.eqEnabled != previous.eqEnabled || updated.eqBands != previous.eqBands || updated.bassBoost != previous.bassBoost) {
                            engine.setEqualizer(updated.eqEnabled, updated.eqBands, updated.bassBoost)
                        }
                        if (updated.mediaCacheEnabled != previous.mediaCacheEnabled) {
                            engine.setMediaCacheEnabled(updated.mediaCacheEnabled)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    message.value = "Couldn’t save your library changes."
                }
            }
        }
    }

    fun clearLyricsCache() {
        viewModelScope.launch(Dispatchers.IO) {
            lyricsCache.clear()
            message.value = "Cleared offline lyrics cache."
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val app = getApplication<Application>()
                val encoded = store.encode(listening.value)
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(encoded.toByteArray(Charsets.UTF_8))
                } ?: error("Unable to open backup destination")
            }
            message.value = if (result.isSuccess) "Backup exported." else "Couldn’t export backup."
        }
    }

    fun importBackup(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val parsed = runCatching {
                val app = getApplication<Application>()
                val text = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Unable to read backup file")
                store.decode(text)
            }
            val restored = parsed.getOrNull()
            if (restored == null) {
                message.value = "Couldn’t read that backup file. Existing data is unchanged."
                return@launch
            }
            change { restored }
            message.value = "Backup restored (${restored.playlists.size} playlists, ${restored.favourites.size} favourites)."
        }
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

    init {
        checkUpdates(automatic = true)
        viewModelScope.launch {
            engine.state.map { if (it.videoMode) it.current else null }
                .distinctUntilChanged()
                .collect { videoDeck.select(it) }
        }
        viewModelScope.launch {
            writes.withLock {
                try {
                    val loaded = ready.await()
                    listening.value = loaded
                    val now = System.currentTimeMillis()
                    runCatching {
                        withContext(Dispatchers.IO) {
                            banditState = banditStore.load()
                            monthStats.value = historyStore.stats(now - HistoryStore.THIRTY_DAYS_MS, now)
                            allStats.value = historyStore.stats(0L, now)
                        }
                    }
                    refreshPicks()
                    refreshMixes()
                    engine.setSpeed(loaded.playbackSpeed)
                    engine.setPitch(loaded.playbackPitch)
                    youtube.audioQuality = loaded.audioQuality
                    engine.setSkipSilence(loaded.skipSilence)
                    engine.setLoudnessNormalization(loaded.loudnessNormalization)
                    engine.setEqualizer(loaded.eqEnabled, loaded.eqBands, loaded.bassBoost)
                    engine.setMediaCacheEnabled(loaded.mediaCacheEnabled)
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
            if (foreground) syncListener()
            refreshStats()
            refreshCacheSize()
            refreshDownloadsLabel()
            viewModelScope.launch(Dispatchers.IO) {
                scrobbleAuthStore.load()?.let { session ->
                    activeScrobbleToken = session.token
                    listenBrainzUser.value = session.username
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
                if (trackKey != lastTrackKey || (track != null && state.elapsed < lastElapsed)) {
                    val cal = java.util.Calendar.getInstance()
                    cachedHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
                    cachedDayOfWeek = cal.get(java.util.Calendar.DAY_OF_WEEK)
                    lastTrackKey = trackKey
                }
                lastElapsed = state.elapsed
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
                    when (action) {
                        is PlayAction.MarkHeard -> change { it.heard(action.track) }
                        is PlayAction.InsertEvent -> {
                            withContext(Dispatchers.IO) { historyStore.recordEvent(action.record) }
                            if (action.record.outcome == ListenOutcome.InstantSkip) {
                                lastShownArms[RecommendationEngine.trackKey(action.record.track)]?.let { arm ->
                                    val next = ContextualBandit.update(banditState, arm, ListenOutcome.InstantSkip, nowMs = action.record.playedAtMs)
                                    banditState = next
                                    withContext(Dispatchers.IO) { banditStore.save(next) }
                                }
                            } else if (!action.record.outcome.isSkip) {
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
                            }
                            if (action.outcome in setOf(ListenOutcome.EarlySkip, ListenOutcome.Substantial, ListenOutcome.Complete)) {
                                lastShownArms[RecommendationEngine.trackKey(action.track)]?.let { arm ->
                                    val next = ContextualBandit.update(banditState, arm, action.outcome, isReplay = action.isReplay, nowMs = System.currentTimeMillis())
                                    banditState = next
                                    withContext(Dispatchers.IO) { banditStore.save(next) }
                                }
                            }
                            if (!action.outcome.isSkip) {
                                refreshStats()
                            }
                        }
                        is PlayAction.NotifyNowPlaying -> {
                            val token = activeScrobbleToken
                            if (!token.isNullOrBlank() && listening.value.listenBrainzEnabled) {
                                viewModelScope.launch(Dispatchers.IO) { listenBrainz.submitNowPlaying(token, action.track) }
                            }
                        }
                        is PlayAction.NotifyScrobble -> {
                            val token = activeScrobbleToken
                            if (!token.isNullOrBlank() && listening.value.listenBrainzEnabled) {
                                viewModelScope.launch(Dispatchers.IO) {
                                    listenBrainz.submitListen(token, action.track, action.listenedAtEpochSec)
                                }
                            }
                        }
                        is PlayAction.TrackCompleted -> {
                            completedSincePicksRefresh++
                            if (RecommendationEngine.needsTasteRefresh(picksRefreshedAtMs, System.currentTimeMillis(), completedSincePicksRefresh)) {
                                refreshPicks()
                            }
                        }
                    }
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cached = homeCache.load()
            if (cached != null && discovery.feed.value.tracks.isEmpty()) {
                discovery.feed.value = cached
            }
        }
        discovery.search("")
        observeNowPlaying()
        observeAutoplay()
        reloadAuth()
    }

    private fun observeAutoplay() {
        viewModelScope.launch {
            engine.state.collect { state ->
                val req = autoplay.maybeRequest(state, listening.value) ?: return@collect
                autoplayJob?.cancel()
                autoplayJob = launch {
                    try {
                        val seed = req.seedTrack
                        val recentEvents = withContext(Dispatchers.IO) {
                            val skipSinceMs = System.currentTimeMillis() - RecommendationEngine.WEEK_MS
                            runCatching {
                                historyStore.recentHistoryForRanking(
                                    skipSinceMs = skipSinceMs,
                                    positiveLimit = 200L,
                                    skipLimit = 200L,
                                )
                            }.getOrDefault(emptyList())
                        }
                        val rawCandidates = withContext(Dispatchers.IO) {
                            when (seed.provider) {
                                youtube.name -> {
                                    val page = youtube.radio(seed, autoplay.continuationFor(seed))
                                    autoplay.saveContinuation(seed, page.continuation)
                                    page.tracks
                                }
                                spotify.name -> {
                                    val matched = spotify.matchedYouTubeId(seed)
                                    if (matched != null) {
                                        val ytSeed = seed.copy(provider = youtube.name, id = matched)
                                        youtube.radio(ytSeed).tracks
                                    } else {
                                        val key = RecommendationEngine.primaryArtistKey(seed.artist.name)
                                        val hood = graphCache.getNeighborhood(key)
                                            ?: spotify.artistNeighborhood(seed.artist.name)?.also {
                                                graphCache.putNeighborhood(key, it)
                                            }
                                        hood?.topTracks.orEmpty()
                                    }
                                }
                                else -> {
                                    val relatedArtist = LocalCooccurrenceGraph
                                        .relatedArtistsForTrack(seed, listening.value, recentEvents, limit = 1)
                                        .firstOrNull()
                                        ?: seed.artist.name.takeIf { RecommendationEngine.isHideableArtist(it) }
                                    if (relatedArtist != null) {
                                        withTimeoutOrNull(8_000L) { catalogue.load("$relatedArtist songs") }?.tracks.orEmpty()
                                    } else emptyList()
                                }
                            }
                        }
                        val accepted = autoplay.acceptResults(
                            request = req,
                            currentPlayback = engine.state.value,
                            candidates = rawCandidates,
                            listening = listening.value,
                            recentEvents = recentEvents,
                            nowMs = System.currentTimeMillis(),
                        )
                        for (track in accepted) engine.append(track)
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
                .map { it.current?.let { track -> track.provider + ":" + track.id } }
                .distinctUntilChanged()
                .collect {
                    lyricJob?.cancel()
                    relatedJob?.cancel()
                    lyrics.value = null
                    related.value = emptyList()
                    lyricsLoading.value = false
                    val track = engine.state.value.current ?: return@collect
                    val target = if (track.durationMs > 0) track else {
                        track.copy(durationMs = engine.state.value.duration)
                    }
                    lyricsLoading.value = true
                    lyricJob = launch {
                        try {
                            val result = withContext(Dispatchers.IO) { lyricsClient.forTrack(target) }
                            lyrics.value = result
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                        } finally {
                            if (isActive) lyricsLoading.value = false
                        }
                    }
                    if (track.provider == youtube.name) {
                        relatedJob = launch {
                            val result = try {
                                withContext(Dispatchers.IO) { youtube.related(track) }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                emptyList()
                            }
                            related.value = result
                        }
                    }
                }
        }
    }

    inner class Browser {
        val feed = MutableStateFlow(Feed())
        var started = false
            private set
        private var searching: Job? = null
        private val collectionParents = ArrayDeque<Feed>()
        private val opened get() = feed.value.collection

        fun page(snapshot: Feed) = BrowsePage(snapshot, ::moreResults, ::openCollection, ::closeCollection, ::retry, ::openArtistByName)

        private fun retry() {
            val item = opened
            when {
                item == null -> search(feed.value.query)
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
        load(0)
        val current = results.feed.value
        if (current.heading == null && (current.source == local.library.name || (current.source == null && current.query.isNotBlank()))) {
            results.search(current.query)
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
        moodJob?.cancel()
        mixesJob?.cancel()
        warmGraphJob?.cancel()
        autoplayJob?.cancel()
        videoDeck.release()
        spotifyLoginJob?.cancel()
        pendingSpotifyCode?.cancel()
        sleepJob?.cancel()
        lyricJob?.cancel()
        relatedJob?.cancel()
        engine.close()
    }
}
