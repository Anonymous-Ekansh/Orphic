package org.aura.player

import android.app.Application
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import okhttp3.OkHttpClient
import org.aura.core.*
import org.aura.db.AuraDatabase
import org.koin.core.context.startKoin
import org.koin.dsl.module
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class AuraApp : Application() {
    // The service may start before the activity. Read the persisted policy on first IO access.
    @Volatile private var policy: Listening? = null
    internal val appVolume = kotlinx.coroutines.flow.MutableStateFlow(1f)
    internal fun setAppVolume(value: Float) {
        appVolume.value = if (value.isFinite()) value.coerceIn(0f, 1f) else 1f
    }
    internal val preferences: Listening
        get() = policy ?: synchronized(this) {
            policy ?: runCatching { ListeningStore(filesDir.resolve("listening.json")).read() }
                .getOrElse { Listening(offlineMode = true) }.also {
                    policy = it
                    setAppVolume(it.appVolume)
                }
        }
    @Volatile internal var playingTrack: Track? = null

    @Synchronized
    internal fun publishPreferences(value: Listening) {
        val previous = policy
        policy = value
        setAppVolume(value.appVolume)
        if (value.offlineMode && previous?.offlineMode != true) streamHttpClient.dispatcher.cancelAll()
    }

    val libraryRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val pauseHistory = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    internal val sound by lazy { SoundOutputs(this) }
    internal val acoustics by lazy { LocalAcousticAnalyzer(cacheDir.resolve("acoustic_cache.json")) }
    val skipIntros = kotlinx.coroutines.flow.MutableStateFlow(false)
    lateinit var segments: SponsorBlockClient
        private set
    val videoActive = kotlinx.coroutines.flow.MutableStateFlow(false)
    val sleepTimer = kotlinx.coroutines.flow.MutableStateFlow(SleepTimer.Off)
    lateinit var youtube: YouTubeProvider
    lateinit var spotify: SpotifyProvider
    @Volatile private var wifiAudioQuality: AudioQuality = AudioQuality.High
    @Volatile private var mobileAudioQuality: AudioQuality? = null
    @Volatile private var activeMetered: Boolean = false

    fun setAudioQuality(wifi: AudioQuality, mobile: AudioQuality?) {
        wifiAudioQuality = wifi
        mobileAudioQuality = mobile
        applyNetworkQuality()
    }

    fun onNetworkMetered(metered: Boolean) {
        if (activeMetered == metered) return
        activeMetered = metered
        applyNetworkQuality()
    }

    private fun applyNetworkQuality() {
        if (!::youtube.isInitialized) return
        youtube.audioQuality = if (activeMetered) (mobileAudioQuality ?: wifiAudioQuality) else wifiAudioQuality
    }
    lateinit var streamHttpClient: OkHttpClient
    lateinit var artworkLoader: ArtworkLoader
    @OptIn(UnstableApi::class)
    @Volatile private var cachedMediaCache: SimpleCache? = null
    private val cacheLock = Any()

    @OptIn(UnstableApi::class)
    fun mediaCache(): SimpleCache = cachedMediaCache ?: synchronized(cacheLock) {
        cachedMediaCache ?: run {
            val dir = cacheDir.resolve("media_cache").apply { mkdirs() }
            val evictor = LeastRecentlyUsedCacheEvictor(256L * 1024L * 1024L)
            SimpleCache(dir, evictor, StandaloneDatabaseProvider(this)).also { cachedMediaCache = it }
        }
    }

    fun mediaCacheBytes(): Long = runCatching {
        cacheDir.resolve("media_cache").walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)

    @OptIn(UnstableApi::class)
    fun clearMediaCache(): Boolean = synchronized(cacheLock) {
        val cache = cachedMediaCache
        if (cache == null) cacheDir.resolve("media_cache").deleteRecursively()
        else runCatching {
            cache.keys.toList().forEach(cache::removeResource)
            cache.keys.isEmpty()
        }.getOrDefault(false)
    }
    private val logLock = Any()
    private val logRing = ArrayDeque<String>(128)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun recordDiagnostic(entry: String) {
        Log.i("OrphicPlayback", entry)
        synchronized(logLock) {
            if (logRing.size >= 120) logRing.removeFirst()
            logRing.addLast("${timeFormat.format(Date())} $entry")
        }
    }

    fun dumpDiagnostics(): String = synchronized(logLock) {
        buildString {
            appendLine("Orphic ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.REVISION}")
            appendLine("Orphic diagnostics (redacted: no URLs, tokens, headers or bodies)")
            appendLine("Entries: ${logRing.size}")
            appendLine("---")
            if (logRing.isEmpty()) appendLine("(no playback events recorded in this session)")
            else logRing.forEach(::appendLine)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = this
        streamHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                if (preferences.offlineMode) throw java.io.IOException("Offline mode is on.")
                chain.proceed(chain.request())
            }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
        coil3.SingletonImageLoader.setSafe { context ->
            coil3.ImageLoader.Builder(context)
                .memoryCache { coil3.memory.MemoryCache.Builder().maxSizePercent(context, 0.12).build() }
                .components { add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { streamHttpClient })) }
                .build()
        }
        val http = HttpClient(OkHttp) {
            engine { preconfigured = streamHttpClient }
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
                socketTimeoutMillis = 20_000
            }
        }
        val diagnostics: (String) -> Unit = { message -> recordDiagnostic(message) }
        artworkLoader = ArtworkLoader(app, streamHttpClient, diagnostics)
        val provider = YouTubeProvider(http, System::currentTimeMillis, diagnostics)
        val spotifyProvider = SpotifyProvider(http, System::currentTimeMillis, provider)
        segments = SponsorBlockClient(http)
        youtube = provider
        spotify = spotifyProvider
        startKoin {
            modules(module {
                single { AuraDatabase(AndroidSqliteDriver(AuraDatabase.Schema, app, "aura.db")) }
                single { HistoryStore(get()) }
                single { DiscoveryMemoryStore(get()) }
                single { LocalAudio(app, get()) }
                single { OfflineDownloads(app, streamHttpClient, provider, spotifyProvider, get(), artworkLoader, diagnostics) { track, file -> acoustics.analyzeFile(track, file) } }
                single { http }
                single { provider }
                single { spotifyProvider }
                single { LyricsDiskCache(app.cacheDir.resolve("lyrics_cache.json")) }
                single { LyricsClient(get(), System::currentTimeMillis, get<LyricsDiskCache>()) }
                single { LyricsTranslationDiskCache(app.cacheDir.resolve("lyrics_translation_cache.json")) }
                single { LyricsTranslator(http.config { followRedirects = false }, get<LyricsTranslationDiskCache>()) }
                single { HomeFeedCache(app.filesDir.resolve("home_cache.json")) }
                single { RecommendationTasteStore(app.filesDir.resolve("recommendation_state.json")) }
                single { ForYouCache(app.filesDir.resolve("for_you_cache.json")) }
                single { GraphCache(app.cacheDir.resolve("graph_cache.json")) }
                single { BanditStore(app.filesDir.resolve("bandit_state.json")) }
                single { WikidataMbidClient(get()) }
                single { ListenBrainzLabsClient(get()) }
                single { KeystoreCipher() }
                single { AuthStore(app.filesDir.resolve("auth_session.bin"), get<KeystoreCipher>()) }
                single { ScrobbleAuthStore(app.filesDir.resolve("scrobble_session.bin"), get<KeystoreCipher>()) }
                single { ListenBrainzClient(get()) }
                single { LastFmAuthStore(app.noBackupFilesDir.resolve("lastfm_session.bin"), get<KeystoreCipher>()) }
                single { LastFmClient(get()) }
                single { UpdateChecker(get()) }
                single { FirebaseListeners(app) }
                single { ListenerProfileStore(app.noBackupFilesDir.resolve("listener.bin"), get<KeystoreCipher>()) }
                single { InnerTubeAuthClient(get(), System::currentTimeMillis, diagnostics) }
                single { YouTubeLibraryClient(get(), System::currentTimeMillis, diagnostics) }
                single {
                    val dm = app.resources.displayMetrics
                    SpotifyDeviceProfile(
                        widthPx = dm.widthPixels.coerceAtLeast(320),
                        heightPx = dm.heightPixels.coerceAtLeast(480),
                        smallestWidthDp = app.resources.configuration.smallestScreenWidthDp.coerceAtLeast(320),
                        densityDpi = dm.densityDpi.coerceAtLeast(160),
                        osRelease = android.os.Build.VERSION.RELEASE ?: "14",
                        sdkInt = android.os.Build.VERSION.SDK_INT,
                        device = android.os.Build.DEVICE ?: "generic",
                        model = android.os.Build.MODEL ?: "Android",
                        brand = android.os.Build.BRAND ?: "android",
                        manufacturer = android.os.Build.MANUFACTURER ?: "Android",
                    )
                }
                single { SpotifyAuthStore(app.filesDir.resolve("spotify_session.bin"), get<KeystoreCipher>()) }
                single { SpotifyConnectClient(get(), System::currentTimeMillis, diagnostics, get<SpotifyDeviceProfile>()) }
                single {
                    Catalogue(
                        defaults = listOf(provider, spotifyProvider, get<LocalAudio>().library),
                        featured = provider,
                        discoverPartners = listOf(spotifyProvider),
                    )
                }
            })
        }
    }
}
