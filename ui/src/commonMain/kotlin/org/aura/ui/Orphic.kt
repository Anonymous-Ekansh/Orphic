package org.aura.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.aura.core.*

private enum class Tab(val icon: Glyph, val label: String) {
    Home(Glyph.Home, "Home"),
    ForYou(Glyph.Spark, "For you"),
    Search(Glyph.Search, "Search"),
    Library(Glyph.Library, "Library"),
}

private data class Destination(val settings: Boolean, val mood: Mood?, val tab: Tab, val forYou: Boolean)

internal class Actions(
    val saved: Listening,
    val change: ((Listening) -> Listening) -> Unit,
    val engine: AudioEngine,
    val sleepTimer: SleepTimer,
    val setSleepTimer: (SleepTimer) -> Unit,
    val openSystemEq: () -> Unit,
    val exportBackup: () -> Unit,
    val importBackup: () -> Unit,
    val exportDiagnostics: () -> Unit,
    val clearLyricsCache: () -> Unit,
    val shareText: (String) -> Unit,
    val shareLyricCard: (Track, String) -> Unit,
    val downloadState: (Track) -> DownloadState = { DownloadState.Idle },
    val downloadStates: Map<String, DownloadState> = emptyMap(),
    val playlistDownloads: Map<String, PlaylistDownloadProgress> = emptyMap(),
    val downloadTrack: (Track) -> Unit = {},
    val downloadPlaylist: (Playlist) -> Unit = {},
    val downloadCollection: (MusicCollection) -> Unit = {},
    val cancelPlaylistDownload: (String) -> Unit = {},
    val checkOfflineReadiness: (Playlist) -> Unit = {},
    val removeDownload: (Track) -> Unit = {},
    val clearDownloadError: (String) -> Unit = {},
    val defaultLyricsLanguage: String = "en",
    val translationOptions: TranslationOptions = TranslationOptions(),
    val chooseTranslation: (String?, TranslationOptions, String) -> Unit = { _, _, _ -> },
    val showTranslation: (Boolean) -> Unit = {},
    val startSideB: (Track) -> Unit = {},
    val importHistory: () -> Unit = {},
    val exportDiscoveryMetrics: () -> Unit = {},
    val openDevices: () -> Unit = {},
    val options: (Track, Pair<Playlist, Int>?) -> Unit,
)

internal val LocalActions = staticCompositionLocalOf<Actions> { error("No player") }
internal val LocalBottomPadding = staticCompositionLocalOf { 96.dp }

class BrowsePage(
    val feed: Feed,
    val more: () -> Unit,
    val open: (MusicCollection) -> Unit,
    val back: () -> Unit,
    val retry: () -> Unit,
    val openArtist: (String) -> Unit = {},
    val openAlbum: (Track) -> Unit = {},
)

@Composable
@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
fun Orphic(
    listening: Listening,
    change: ((Listening) -> Listening) -> Unit,
    darkTheme: Boolean,
    motionAllowed: Boolean,
    sleepTimer: SleepTimer,
    setSleepTimer: (SleepTimer) -> Unit,
    home: BrowsePage,
    results: BrowsePage,
    sources: List<String>,
    selectSource: (String?) -> Unit,
    selectFilter: (SearchFilter) -> Unit,
    search: (String) -> Unit,
    library: Page,
    state: Playback,
    engine: AudioEngine,
    add: () -> Unit,
    forget: (Track) -> Unit,
    more: () -> Unit,
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    related: List<Track>,
    message: String?,
    dismiss: () -> Unit,
    picks: Feed = Feed(),
    retryPicks: () -> Unit = {},
    pickReasons: List<RankedRecommendation> = emptyList(),
    dailyMixes: List<DailyMix> = emptyList(),
    mixes: Feed = Feed(),
    outputSound: OutputSound = OutputSound("Speaker", SoundProfile()),
    setSound: (SoundProfile) -> Unit = {},
    removeCurve: (String) -> Unit = {},
    importAutoEq: () -> Unit = {},
    openSystemEq: () -> Unit = {},
    exportPlaylist: (Playlist) -> Unit = {},
    exportBackup: () -> Unit = {},
    importBackup: () -> Unit = {},
    pendingBackupTitle: String? = null,
    pendingBackupSummary: String? = null,
    onConfirmBackup: () -> Unit = {},
    onDismissBackup: () -> Unit = {},
    devices: DeviceActions = DeviceActions(),
    exportDiagnostics: () -> Unit = {},
    importHistory: () -> Unit = {},
    exportDiscoveryMetrics: () -> Unit = {},
    clearLyricsCache: () -> Unit = {},
    shareText: (String) -> Unit = {},
    shareLyricCard: (Track, String) -> Unit = { track, line ->
        shareText("“$line”\n— ${track.title} · ${track.artist.name} (Orphic)")
    },
    dynamicAccent: Int? = null,
    videoStage: @Composable () -> Unit = {},
    immersiveVideo: @Composable () -> Unit = {},
    permissions: List<PermissionEntry> = emptyList(),
    requestPermission: (PermissionKey) -> Unit = {},
    authState: AuthState = AuthState.SignedOut,
    startSignIn: () -> Unit = {},
    signOut: () -> Unit = {},
    spotifyAuthState: SpotifyAuthState = SpotifyAuthState.Disconnected,
    importState: ImportSheetState = ImportSheetState(),
    onImportLink: (String) -> Unit = {},
    onLoadYouTubePlaylists: () -> Unit = {},
    onLoadSpotifyPlaylists: () -> Unit = {},
    onImportRemotePlaylist: (RemotePlaylistSummary) -> Unit = {},
    onStartSpotifyEmailLogin: (String) -> Unit = {},
    onSubmitSpotifyCode: (String) -> Unit = {},
    onCancelSpotifyLogin: () -> Unit = {},
    onDisconnectSpotify: () -> Unit = {},
    onResolveImportConflict: (PlaylistMergeMode) -> Unit = {},
    onDismissImportConflict: () -> Unit = {},
    onClearImportError: () -> Unit = {},
    onSyncPlaylist: (Playlist) -> Unit = {},
    monthStats: ListeningStats = ListeningStats(),
    allStats: ListeningStats = ListeningStats(),
    onClearStats: () -> Unit = {},
    onRefreshStats: () -> Unit = {},
    cacheSizeLabel: String = "",
    clearMediaCache: () -> Unit = {},
    downloadsLabel: String = "",
    clearDownloads: () -> Unit = {},
    downloadStates: Map<String, DownloadState> = emptyMap(),
    playlistDownloads: Map<String, PlaylistDownloadProgress> = emptyMap(),
    isTrackDownloaded: (Track) -> Boolean = { it.isDownloadedLocal() },
    onDownloadTrack: (Track) -> Unit = {},
    onDownloadPlaylist: (Playlist) -> Unit = {},
    onDownloadCollection: (MusicCollection) -> Unit = {},
    onCancelPlaylistDownload: (String) -> Unit = {},
    offlineReadiness: OfflineReadinessState = OfflineReadinessState(),
    onCheckOfflineReadiness: (Playlist) -> Unit = {},
    onPlayOfflineAvailable: (Playlist) -> Unit = {},
    onDismissOfflineReadiness: () -> Unit = {},
    onRemoveDownload: (Track) -> Unit = {},
    onClearDownloadError: (String) -> Unit = {},
    listenBrainzUser: String? = null,
    listenBrainzBusy: Boolean = false,
    listenBrainzError: String? = null,
    onConnectListenBrainz: (String) -> Unit = {},
    onDisconnectListenBrainz: () -> Unit = {},
    lastFmConnected: Boolean = false,
    lastFmError: String? = null,
    onConnectLastFm: (String, String, String) -> Unit = { _, _, _ -> },
    onDisconnectLastFm: () -> Unit = {},
    canHarmonicSort: Boolean = false,
    onHarmonicSortQueue: () -> Unit = {},
    installedVersion: String,
    listener: ListenerProfile?,
    savingListener: Boolean,
    listenerError: String?,
    saveListener: (String, String?, Boolean, Boolean) -> Unit,
    countAvailable: Boolean,
    onCountChange: (Boolean, Boolean) -> Unit,
    update: UpdateStatus.Available?,
    dismissUpdate: () -> Unit,
    downloadUpdate: (UpdateStatus.Available) -> Unit,
    updateLabel: String = "Check for updates",
    onCheckUpdates: () -> Unit = {},
    contactUs: () -> Unit = {},
    selectedMood: Mood? = null,
    moodFeed: Feed = Feed(),
    openMood: (Mood) -> Unit = {},
    refreshMood: (Mood) -> Unit = {},
    closeMood: () -> Unit = {},
    forYouSections: List<RecommendationSection> = emptyList(),
    forYouLoading: Boolean = false,
    forYouNotice: String? = null,
    recommendationQuality: RecommendationQuality = RecommendationQuality(),
    openForYou: () -> Unit = {},
    refreshForYou: () -> Unit = {},
    onVisibleRecommendations: (List<Track>) -> Unit = {},
    onPlayRecommendation: (RecommendationSection, Track) -> Unit = { _, _ -> },
    onPlaySearch: (Feed, Track) -> Unit = { _, _ -> },
    onNotForMe: (Track) -> Unit = {},
    lyricsTranslation: LyricsTranslationResult? = null,
    lyricsTranslating: Boolean = false,
    onRetryLyricsTranslation: () -> Unit = {},
    defaultLyricsLanguage: String = "en",
    translationOptions: TranslationOptions = TranslationOptions(),
    chooseTranslation: (String?, TranslationOptions, String) -> Unit = { _, _, _ -> },
    showTranslation: (Boolean) -> Unit = {},
    sideB: SideBState = SideBState(),
    sideBActions: SideBActions = SideBActions(),
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var showForYou by rememberSaveable { mutableStateOf(false) }
    var reselect by remember { mutableIntStateOf(0) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var fullscreenVideo by rememberSaveable { mutableStateOf(false) }
    var queue by rememberSaveable { mutableStateOf(false) }
    var editingStep by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    var askedPrefs by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(listener, listening.setupComplete, listening.preferredLanguages, listening.preferredGenres) {
        if (listener != null && listening.setupComplete && !askedPrefs &&
            listening.preferredLanguages.isEmpty() && listening.preferredGenres.isEmpty()
        ) {
            askedPrefs = true
            editingStep = OnboardingStep.Personalise
        }
    }
    var showDevices by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var showStats by rememberSaveable { mutableStateOf(false) }
    var showEq by rememberSaveable { mutableStateOf(false) }
    var showListenBrainz by rememberSaveable { mutableStateOf(false) }
    var showLastFm by rememberSaveable { mutableStateOf(false) }
    var replay by remember { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var pendingDownload by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var options by remember { mutableStateOf<Track?>(null) }
    var origin by remember { mutableStateOf<Pair<Playlist, Int>?>(null) }
    val screens = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val actions = remember(
        listening, engine, sleepTimer, openSystemEq, exportBackup, importBackup, exportDiagnostics, importHistory, exportDiscoveryMetrics,
        clearLyricsCache, shareText, shareLyricCard, downloadStates, playlistDownloads, onDownloadTrack,
        onDownloadPlaylist, onDownloadCollection, onCancelPlaylistDownload, onRemoveDownload, defaultLyricsLanguage, translationOptions, chooseTranslation, showTranslation,
    ) {
        Actions(
            listening, change, engine, sleepTimer, setSleepTimer,
            openSystemEq, exportBackup, importBackup, exportDiagnostics, clearLyricsCache, shareText, shareLyricCard,
            importHistory = importHistory, exportDiscoveryMetrics = exportDiscoveryMetrics,
            downloadState = { track ->
                downloadStates[downloadKey(track)] ?: if (isTrackDownloaded(track)) DownloadState.Completed else DownloadState.Idle
            },
            downloadStates = downloadStates,
            playlistDownloads = playlistDownloads,
            downloadTrack = { track -> pendingDownload = track.title to { onDownloadTrack(track) } },
            cancelPlaylistDownload = onCancelPlaylistDownload,
            downloadCollection = { collection ->
                pendingDownload = collection.title to { onDownloadCollection(collection) }
            },
            downloadPlaylist = { playlist -> pendingDownload = playlist.name to { onDownloadPlaylist(playlist) } },
            checkOfflineReadiness = onCheckOfflineReadiness,
            removeDownload = onRemoveDownload,
            clearDownloadError = onClearDownloadError,
            defaultLyricsLanguage = defaultLyricsLanguage,
            translationOptions = translationOptions,
            chooseTranslation = chooseTranslation,
            showTranslation = showTranslation,
            openDevices = { showDevices = true },
            startSideB = sideBActions.onStart,
        ) { track, from ->
            origin = from
            options = track
        }
    }
    fun navigate(target: Tab) {
        focus.clearFocus()
        expanded = false
        settings = false
        closeMood()
        showForYou = false
        tab = target
    }
    LaunchedEffect(tab) {
        if (tab == Tab.ForYou) openForYou()
    }
    val activePage = if (tab == Tab.Home) home else results
    val full = expanded && state.current != null
    val immersive = full && fullscreenVideo && state.videoMode && state.current?.availability == Availability.Stream
    if (immersive) immersiveVideo()
    LaunchedEffect(immersive) { if (!immersive) fullscreenVideo = false }
    val hasMini = state.current != null
    val bottomClearance = when {
        ime -> 18.dp
        settings -> if (hasMini) 96.dp else 28.dp
        hasMini -> 168.dp
        else -> 96.dp
    }
    val effectiveMotion = motionAllowed && listening.motionMode == MotionMode.System
    BackHandler(full || selectedMood != null || showForYou || settings || activePage.feed.heading != null || tab != Tab.Home) {
        when {
            full -> expanded = false
            selectedMood != null -> closeMood()
            showForYou -> showForYou = false
            settings -> settings = false
            activePage.feed.heading != null && (tab == Tab.Home || tab == Tab.Search) -> activePage.back()
            else -> navigate(Tab.Home)
        }
    }
    Theme(
        dark = darkTheme,
        motion = effectiveMotion,
        amoled = listening.themeMode == ThemeMode.Amoled,
        marquee = listening.marqueeEnabled,
        accent = listening.accent,
        customAccentHex = listening.customAccentHex,
        glass = listening.glassBlur,
        haptics = listening.hapticsEnabled,
    ) {
        val p = O
        val haptics = LocalHapticFeedback.current
        val visibleTabs = remember(listening.hiddenNavTabs) {
            Tab.entries.filter { it == Tab.Home || it.name !in listening.hiddenNavTabs }.takeIf { it.size >= 2 } ?: listOf(Tab.Home, Tab.Library)
        }
        LaunchedEffect(visibleTabs) {
            if (tab !in visibleTabs) tab = visibleTabs.first()
        }
        CompositionLocalProvider(
            LocalActions provides actions,
            LocalBottomPadding provides bottomClearance,
        ) {
            if (listener == null || listener.name.equals("Listener", ignoreCase = true)) {
                ListenerWelcome(countAvailable, savingListener, listenerError, saveListener)
                return@CompositionLocalProvider
            }
            if (showDevices) DevicesDialog(devices) { showDevices = false }
            DeviceRequest(devices)
            if (pendingBackupTitle != null && pendingBackupSummary != null) {
                AlertDialog(
                    onDismissRequest = onDismissBackup,
                    containerColor = p.sheetBg,
                    title = { Text(pendingBackupTitle, color = p.ink, fontWeight = FontWeight.SemiBold) },
                    text = { Text(pendingBackupSummary, color = p.sub, fontSize = 14.sp, lineHeight = 20.sp) },
                    confirmButton = {
                        Button(
                            onClick = onConfirmBackup,
                            colors = ButtonDefaults.buttonColors(containerColor = p.lime, contentColor = p.onLime),
                        ) { Text("Replace library", fontWeight = FontWeight.SemiBold) }
                    },
                    dismissButton = {
                        TextButton(onClick = onDismissBackup) { Text("Cancel", color = p.sub) }
                    },
                )
            }
            if (!listening.setupComplete || editingStep != null) {
                Welcome(
                    editingStep = editingStep,
                    permissions = permissions,
                    requestPermission = requestPermission,
                    authState = authState,
                    startSignIn = startSignIn,
                    signOut = signOut,
                    error = message,
                    dismiss = dismiss,
                ) { editingStep = null }
                return@CompositionLocalProvider
            }
            BoxWithConstraints(Modifier.fillMaxSize().background(p.bg)) {
                val tablet = maxWidth >= 720.dp && !immersive
                val bounds = if (immersive) Modifier else Modifier.safeDrawingPadding().imePadding().widthIn(max = if (tablet) 1180.dp else 760.dp)
                SharedTransitionLayout(bounds.fillMaxSize().align(Alignment.TopCenter)) {
                    AnimatedContent(
                        targetState = full,
                        transitionSpec = {
                            if (effectiveMotion) {
                                if (targetState) (fadeIn(tween(210)) + slideInVertically(tween(325)) { it / 10 }) togetherWith fadeOut(tween(180))
                                else fadeIn(tween(200)) togetherWith (fadeOut(tween(190)) + slideOutVertically(tween(280)) { it / 10 })
                            }
                            else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        },
                        label = "playerShell",
                    ) { isFull ->
                        val current = state.current
                        val cover = if (effectiveMotion && current != null) Modifier.sharedElement(
                            sharedContentState = rememberSharedContentState(current.provider to current.id),
                            animatedVisibilityScope = this,
                            boundsTransform = { _, _ -> androidx.compose.animation.core.spring(.9f, 410f) },
                        ) else Modifier
                        if (isFull) {
                            NowPlaying(state, engine, { expanded = false }, { queue = true }, lyrics, lyricsLoading, related, cover,
                                if (listening.dynamicColors) dynamicAccent else null, videoStage, immersive,
                                lyricsTranslation = lyricsTranslation, lyricsTranslating = lyricsTranslating,
                                onRetryTranslation = onRetryLyricsTranslation) { fullscreenVideo = it }
                        } else {
                            Row(Modifier.fillMaxSize()) {
                                if (tablet && !settings) {
                                    SideNavRail(
                                        tabs = visibleTabs,
                                        selected = tab,
                                        onSelect = { target ->
                                            if (listening.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (target == tab) reselect++
                                            if ((target == Tab.Home || target == Tab.Search) && tab == target && activePage.feed.heading != null) {
                                                activePage.back()
                                            } else navigate(target)
                                        },
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                AnimatedContent(
                                    targetState = Destination(settings, selectedMood, tab, showForYou),
                                    transitionSpec = {
                                        if (!effectiveMotion) {
                                            EnterTransition.None togetherWith ExitTransition.None
                                        } else {
                                            val enteringMood = targetState.mood != null && initialState.mood == null
                                            val leavingMood = targetState.mood == null && initialState.mood != null
                                            when {
                                                enteringMood -> (fadeIn(tween(190)) + slideInVertically(tween(240)) { it / 16 }) togetherWith fadeOut(tween(120))
                                                leavingMood -> fadeIn(tween(170)) togetherWith (fadeOut(tween(140)) + slideOutVertically(tween(200)) { it / 16 })
                                                else -> {
                                                    val targetOrd = if (targetState.forYou) 2 else if (targetState.settings) 3 else targetState.tab.ordinal
                                                    val initOrd = if (initialState.forYou) 2 else if (initialState.settings) 3 else initialState.tab.ordinal
                                                    val direction = if (targetOrd > initOrd) 1 else -1
                                                    (fadeIn(tween(180, delayMillis = 35)) +
                                                        slideInHorizontally(tween(230)) { direction * it / 18 }) togetherWith
                                                        fadeOut(tween(110))
                                                }
                                            }
                                        }
                                    },
                                    label = "destination",
                                ) { (showSettings, activeMood, page, showForYouPage) ->
                                    if (showSettings) Settings(
                                        listener = listener,
                                        countAvailable = countAvailable,
                                        onCountChange = onCountChange,
                                        darkTheme = darkTheme,
                                        motion = effectiveMotion,
                                        current = state.current,
                                        signal = state.signal,
                                        authState = authState,
                                        spotifyAuthState = spotifyAuthState,
                                        preferences = { editingStep = OnboardingStep.Personalise },
                                        openAccount = { editingStep = OnboardingStep.Account },
                                        openImport = { showImport = true },
                                        openStats = { onRefreshStats(); showStats = true },
                                        openEq = { showEq = true },
                                        openListenBrainz = { showListenBrainz = true },
                                        listenBrainzUser = listenBrainzUser,
                                        openLastFm = { showLastFm = true },
                                        lastFmConnected = lastFmConnected,
                                        cacheSizeLabel = cacheSizeLabel,
                                        clearMediaCache = clearMediaCache,
                                        downloadsLabel = downloadsLabel,
                                        clearDownloads = clearDownloads,
                                        installedVersion = installedVersion,
                                        updateLabel = updateLabel,
                                        onCheckUpdates = onCheckUpdates,
                                        contactUs = contactUs,
                                    ) { settings = false }
                                    else if (showForYouPage) ForYouScreen(
                                        sections = forYouSections,
                                        loading = forYouLoading,
                                        notice = forYouNotice,
                                        adventure = listening.adventure,
                                        current = state.current,
                                        onAdventure = { level -> change { it.copy(adventure = level) } },
                                        onRefresh = refreshForYou,
                                        onBack = { showForYou = false },
                                        onVisible = { if (!full) onVisibleRecommendations(it) },
                                        onPlay = onPlayRecommendation,
                                        onNotForMe = onNotForMe,
                                    )
                                    else if (activeMood != null) MoodScreen(
                                        mood = activeMood,
                                        feed = moodFeed,
                                        current = state.current,
                                        onSelectMood = openMood,
                                        onRefresh = refreshMood,
                                        onBack = closeMood,
                                    )
                                    else screens.SaveableStateProvider(page.name) {
                                        when (page) {
                                            Tab.Home, Tab.Search -> {
                                                val browser = if (page == Tab.Home) home else results
                                                Discover(
                                                    page == Tab.Home, browser.feed, sources, selectSource, selectFilter,
                                                    search, browser.more, browser.open, browser.back,
                                                    state.current, { settings = true }, browser.retry, picks, retryPicks,
                                                    reselect, { replay = true }, { editingStep = OnboardingStep.Personalise },
                                                    trending = home.feed.tracks,
                                                    topArtists = allStats.topArtists,
                                                    topTracks = allStats.topTracks,
                                                    forgotten = allStats.forgotten,
                                                    pickReasons = pickReasons,
                                                    dailyMixes = dailyMixes,
                                                    mixes = mixes,
                                                    onQuickSearch = { query ->
                                                        change { it.rememberedSearch(query) }
                                                        search(query)
                                                        navigate(Tab.Search)
                                                    },
                                                    onOpenArtist = browser.openArtist,
                                                    onOpenMood = { mood ->
                                                        focus.clearFocus()
                                                        openMood(mood)
                                                    },
                                                    onPlaySearch = onPlaySearch,
                                                    forYouSections = forYouSections,
                                                    onVisibleRecommendations = { if (!full) onVisibleRecommendations(it) },
                                                    onPlayRecommendation = onPlayRecommendation,
                                                    onOpenForYou = {
                                                        focus.clearFocus()
                                                        if (Tab.ForYou in visibleTabs) navigate(Tab.ForYou)
                                                        else {
                                                            openForYou()
                                                            showForYou = true
                                                        }
                                                    },
                                                )
                                            }
                                            Tab.ForYou -> ForYouScreen(
                                                sections = forYouSections,
                                                loading = forYouLoading,
                                                notice = forYouNotice,
                                                adventure = listening.adventure,
                                                current = state.current,
                                                onAdventure = { level -> change { it.copy(adventure = level) } },
                                                onRefresh = refreshForYou,
                                                onBack = { navigate(Tab.Home) },
                                                onVisible = { if (!full) onVisibleRecommendations(it) },
                                                onPlay = onPlayRecommendation,
                                                onNotForMe = onNotForMe,
                                            )
                                            Tab.Library -> Library(
                                                library, state.current, add, more, { settings = true }, { queue = true },
                                                openImport = { onClearImportError(); showImport = true },
                                                exportPlaylist = exportPlaylist,
                                                openStats = { onRefreshStats(); showStats = true },
                                                onSyncPlaylist = onSyncPlaylist,
                                                reselect = reselect,
                                            )
                                        }
                                    }
                                }
                                if (!ime) {
                                    Box(
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .background(Brush.verticalGradient(0f to Color.Transparent, .65f to p.bg.copy(alpha = .86f), 1f to p.bg))
                                            .padding(top = 14.dp, bottom = 9.dp),
                                    ) {
                                        Column(
                                            Modifier.fillMaxWidth(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            val notice = message ?: state.error
                                            if (notice != null) Notice(
                                                notice,
                                                if (message != null) "OK" else "Retry",
                                                if (message != null) dismiss else engine::toggle,
                                            )
                                            MiniPlayer(state, engine, cover, { queue = true }) { expanded = true }
                                            if (hasMini && !settings && !tablet) Spacer(Modifier.height(8.dp))
                                            if (!settings && !tablet) NavigationStrip(
                                                tabs = visibleTabs,
                                                selected = tab,
                                                onSelect = { target ->
                                                    if (listening.hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    if (target == tab) reselect++
                                                    if ((target == Tab.Home || target == Tab.Search) && tab == target && activePage.feed.heading != null) {
                                                        activePage.back()
                                                    } else navigate(target)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            }
                        }
                    }
                }
                if (update != null && !immersive && !replay && !queue && !full) {
                    UpdateBanner(update, dismissUpdate, { downloadUpdate(update) },
                        Modifier.align(Alignment.TopCenter).safeDrawingPadding().widthIn(max = 520.dp)
                            .padding(horizontal = Gut, vertical = 10.dp))
                }
                if (replay) {
                    BackHandler { replay = false }
                    OrphicOpening(ready = true, animate = effectiveMotion, freshLaunch = true,
                        windowReady = true) { replay = false }
                }
                if (queue) ModalBottomSheet(
                    onDismissRequest = { queue = false },
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    containerColor = p.sheetBg,
                    contentColor = p.ink,
                    dragHandle = {
                        Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
                    },
                ) {
                    CompositionLocalProvider(LocalBottomPadding provides 32.dp) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        0f to p.lime.copy(alpha = if (p.dark) 0.06f else 0.04f),
                                        0.28f to Color.Transparent,
                                    )
                                )
                                .heightIn(max = (LocalWindowInfo.current.containerSize.height / LocalDensity.current.density * 0.78f).dp)
                        ) { Queue(state, engine, canHarmonicSort, onHarmonicSortQueue) }
                    }
                }
                options?.let {
                    TrackOptions(
                        it, origin, state, forget,
                        onFindPlayable = { track ->
                            navigate(Tab.Search)
                            selectSource("YouTube")
                            selectFilter(SearchFilter.Songs)
                            search(track.title + " " + track.artist.name)
                        },
                        onGoToAlbum = { track ->
                            options = null
                            focus.clearFocus()
                            navigate(Tab.Search)
                            results.openAlbum(track)
                        },
                    ) { options = null }
                }
                if (sideB.open) {
                    SideBSheet(
                        state = sideB,
                        playback = state,
                        listening = listening,
                        libraryTracks = library.tracks,
                        actions = sideBActions,
                    )
                }
                if (offlineReadiness.open) {
                    OfflineReadinessSheet(
                        state = offlineReadiness,
                        onPlayAvailable = onPlayOfflineAvailable,
                        onDownloadMissing = { pl ->
                            onDismissOfflineReadiness()
                            pendingDownload = pl.name to { onDownloadPlaylist(pl) }
                        },
                        onRecheck = onCheckOfflineReadiness,
                        onDismiss = onDismissOfflineReadiness,
                    )
                }
                if (showEq) {
                    EqSheet(
                        sound = outputSound,
                        update = setSound,
                        removeCurve = removeCurve,
                        importAutoEq = importAutoEq,
                        onOpenSystemEq = openSystemEq,
                        onDismiss = { showEq = false },
                    )
                }
                if (showListenBrainz) {
                    ListenBrainzSheet(
                        username = listenBrainzUser,
                        enabled = listening.listenBrainzEnabled,
                        busy = listenBrainzBusy,
                        error = listenBrainzError,
                        onConnect = onConnectListenBrainz,
                        onToggleEnabled = { enabled -> change { it.copy(listenBrainzEnabled = enabled) } },
                        onDisconnect = onDisconnectListenBrainz,
                        onDismiss = { showListenBrainz = false },
                    )
                }
                if (showLastFm) {
                    LastFmSheet(
                        connected = lastFmConnected,
                        enabled = listening.lastFmEnabled,
                        error = lastFmError,
                        onConnect = onConnectLastFm,
                        onToggleEnabled = { enabled -> change { it.copy(lastFmEnabled = enabled) } },
                        onDisconnect = onDisconnectLastFm,
                        onDismiss = { showLastFm = false },
                    )
                }
                if (showStats) {
                    StatsSheet(
                        monthStats = monthStats,
                        allStats = allStats,
                        current = state.current,
                        onPlay = { list, track -> engine.play(Playlist("Top tracks", list), track) },
                        onOpenArtist = { artist ->
                            navigate(Tab.Search)
                            results.openArtist(artist)
                        },
                        onShare = shareText,
                        onClear = onClearStats,
                        onDismiss = { showStats = false },
                        recommendationQuality = recommendationQuality,
                    )
                }
                if (showImport) {
                    ImportPlaylistSheet(
                        state = importState,
                        authState = authState,
                        spotifyAuthState = spotifyAuthState,
                        onImportLink = onImportLink,
                        onLoadYouTube = onLoadYouTubePlaylists,
                        onLoadSpotify = onLoadSpotifyPlaylists,
                        onImportRemote = onImportRemotePlaylist,
                        onConnectYouTube = startSignIn,
                        onStartSpotifyEmailLogin = onStartSpotifyEmailLogin,
                        onSubmitSpotifyCode = onSubmitSpotifyCode,
                        onCancelSpotifyLogin = onCancelSpotifyLogin,
                        onDisconnectSpotify = onDisconnectSpotify,
                        onResolveConflict = onResolveImportConflict,
                        onDismissConflict = onDismissImportConflict,
                        onDismiss = {
                            onDismissImportConflict()
                            showImport = false
                        },
                    )
                }
            }
            pendingDownload?.let { (title, save) ->
                AlertDialog(
                    onDismissRequest = { pendingDownload = null },
                    containerColor = p.sheetBg,
                    title = { Text("Save “$title” offline?", color = p.ink) },
                    text = { Text("Only save tracks you have permission to download from the provider and rights holder. Streaming alone doesn’t grant permission. Unavailable tracks are skipped. Browsed albums and playlists also get a library copy when eligible.", color = p.sub) },
                    confirmButton = {
                        TextButton(onClick = { pendingDownload = null; save() }) {
                            Text("I have permission", color = p.limeInk)
                        }
                    },
                    dismissButton = { TextButton(onClick = { pendingDownload = null }) { Text("Cancel", color = p.sub) } },
                )
            }
        }
    }
}

@Composable
private fun SideNavRail(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit) {
    val p = O
    Column(
        Modifier
            .width(88.dp)
            .fillMaxHeight()
            .padding(start = 12.dp, top = 18.dp, bottom = 18.dp)
            .dockSurface(RoundedCornerShape(26.dp), elevation = 6.dp)
            .padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        tabs.forEach { item ->
            val isSelected = selected == item
            val tint by animateColorAsState(
                targetValue = if (isSelected) p.limeInk else p.sub,
                animationSpec = tween(if (LocalMotion.current) 180 else 0),
                label = "railTint",
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (isSelected) p.lime.copy(alpha = if (p.dark) 0.14f else 0.22f) else Color.Transparent)
                    .selectable(isSelected, role = Role.Tab) { onSelect(item) }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Symbol(item.icon, tint = tint, size = 22.dp)
                Text(
                    item.label,
                    color = tint,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.padding(top = 3.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun NavigationStrip(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit) {
    val p = O
    val motion = LocalMotion.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var preview by remember { mutableStateOf<Tab?>(null) }
    val target = preview ?: selected
    val targetIdx = tabs.indexOf(target).coerceAtLeast(0)
    val position by animateFloatAsState(
        (if (rtl) tabs.lastIndex - targetIdx else targetIdx).toFloat(),
        tween(if (motion) 190 else 0), label = "tabPosition",
    )
    val navigate by rememberUpdatedState(onSelect)
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 420.dp).fillMaxWidth()
            .dockSurface(elevation = 12.dp)
            .padding(5.dp)
            .drawBehind {
                val width = size.width / tabs.size.coerceAtLeast(1)
                val radius = CornerRadius(size.height / 2)
                val left = position * width
                drawRoundRect(p.lime.copy(alpha = if (p.dark) .14f else .22f),
                    Offset(left, 0f), Size(width, size.height), radius)
                drawRoundRect(
                    p.limeInk.copy(alpha = if (p.dark) .28f else .22f),
                    Offset(left, .5f), Size(width, size.height - 1f), radius,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1f),
                )
            }
            .pointerInput(rtl, tabs) {
                detectHorizontalDragGestures(
                    onDragCancel = { preview = null },
                    onDragEnd = {
                        preview?.let(navigate)
                        preview = null
                    },
                ) { change, _ ->
                    change.consume()
                    val index = (change.position.x / size.width * tabs.size).toInt().coerceIn(0, tabs.lastIndex)
                    preview = tabs[if (rtl) tabs.lastIndex - index else index]
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { item ->
            val isSelected = selected == item
            val tint by animateColorAsState(
                targetValue = if (item == target) p.limeInk else p.sub,
                animationSpec = if (motion) tween(180) else tween(0),
                label = "navTint",
            )
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .selectable(isSelected, role = Role.Tab) { onSelect(item) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Symbol(item.icon, tint = tint, size = 22.dp)
                Text(
                    item.label,
                    color = tint,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun UpdateBanner(
    release: UpdateStatus.Available,
    dismiss: () -> Unit,
    download: () -> Unit,
    modifier: Modifier,
) {
    val p = O
    Surface(modifier.fillMaxWidth(), shape = EdgeCover, color = p.sheetBg, shadowElevation = 8.dp) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 10.dp)) {
            Heading("Orphic ${release.version} is ready", 21)
            Text(
                release.notes ?: "A new version of Orphic is available on GitHub.",
                modifier = Modifier.padding(vertical = 10.dp).heightIn(max = 140.dp).verticalScroll(rememberScrollState()),
                color = p.sub, fontSize = 14.sp, lineHeight = 20.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = dismiss) { Text("Later", color = p.sub) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = download, colors = ButtonDefaults.buttonColors(containerColor = p.lime, contentColor = p.onLime)) {
                    Text("Update Now", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
