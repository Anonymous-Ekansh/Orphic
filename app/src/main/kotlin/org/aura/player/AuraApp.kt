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
    override fun onCreate() {
        super.onCreate()
        val app = this
        startKoin {
            modules(module {
                single { AuraDatabase(AndroidSqliteDriver(AuraDatabase.Schema, app, "aura.db")) }
                single { LocalAudio(app, get()) }
                single { HttpClient(OkHttp) { install(HttpTimeout) } }
                single { ArchiveClient(get()) }
                single { MusicBrainz(get(), System::currentTimeMillis, BuildConfig.SUPPORT_EMAIL) }
                single {
                    val now = System::currentTimeMillis
                    val audius = Audius(get(), now)
                    val musopen = Musopen(get(), now, get<ArchiveClient>()::manifest)
                    Catalogue(
                        defaults = listOf(audius, get<MusicBrainz>(), get<LocalAudio>().library, musopen),
                        optional = listOf(Netlabels(get(), now)),
                        featured = audius
                    )
                }
            })
        }
    }
}
