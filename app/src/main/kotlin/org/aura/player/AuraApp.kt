package org.aura.player

import android.app.Application
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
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
            })
        }
    }
}
