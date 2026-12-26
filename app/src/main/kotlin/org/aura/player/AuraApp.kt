package org.aura.player

import android.app.Application
import android.util.Log
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import okhttp3.OkHttpClient
import org.aura.core.*
import org.aura.db.AuraDatabase
import org.koin.core.context.startKoin
import org.koin.dsl.module
import java.util.concurrent.TimeUnit

class AuraApp : Application() {
    lateinit var youtube: YouTubeProvider
    lateinit var spotify: SpotifyProvider
    lateinit var streamHttpClient: OkHttpClient

    override fun onCreate() {
        super.onCreate()
        val app = this
        streamHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
        val http = HttpClient(OkHttp) {
            engine { preconfigured = streamHttpClient }
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
                socketTimeoutMillis = 20_000
            }
        }
        val diagnostics: (String) -> Unit = { message -> Log.i("OrphicPlayback", message) }
        val provider = YouTubeProvider(http, System::currentTimeMillis, diagnostics)
        val spotifyProvider = SpotifyProvider(http, provider, System::currentTimeMillis)
        youtube = provider
        spotify = spotifyProvider
        startKoin {
            modules(module {
                single { AuraDatabase(AndroidSqliteDriver(AuraDatabase.Schema, app, "aura.db")) }
                single { LocalAudio(app, get()) }
                single { http }
                single { provider }
                single { spotifyProvider }
                single { LyricsDiskCache(app.cacheDir.resolve("lyrics_cache.json")) }
                single { LyricsClient(get(), System::currentTimeMillis, get<LyricsDiskCache>()) }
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
