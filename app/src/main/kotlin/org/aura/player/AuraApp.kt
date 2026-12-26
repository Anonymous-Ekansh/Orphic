package org.aura.player

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import org.aura.core.*
import org.aura.db.AuraDatabase
import org.koin.core.context.startKoin
import org.koin.dsl.module

class AuraApp : Application() {
    lateinit var youtube: YouTubeProvider
    lateinit var spotify: SpotifyProvider

    override fun onCreate() {
        super.onCreate()
        val app = this
        val http = HttpClient(OkHttp) {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
                socketTimeoutMillis = 20_000
            }
        }
        val provider = YouTubeProvider(http, System::currentTimeMillis)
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
                single { LyricsClient(get(), System::currentTimeMillis) }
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
