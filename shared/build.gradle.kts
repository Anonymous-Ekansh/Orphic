plugins {
    kotlin("multiplatform")
    id("com.android.library")
    id("app.cash.sqldelight")
}

kotlin {
    jvmToolchain(17)
    androidTarget()
    jvm()
    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("io.ktor:ktor-client-core:3.1.3")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        androidMain.dependencies { api("app.cash.sqldelight:android-driver:2.1.0") }
        jvmTest.dependencies {
            implementation("app.cash.sqldelight:sqlite-driver:2.1.0")
            implementation("io.ktor:ktor-client-okhttp:3.1.3")
            implementation("io.ktor:ktor-client-mock:3.1.3")
        }
    }
}
android {
    namespace = "org.aura.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
sqldelight {
    databases {
        create("AuraDatabase") { packageName.set("org.aura.db") }
    }
}

tasks.named<Test>("jvmTest") {
    inputs.property("live", providers.environmentVariable("AURA_LIVE").orElse("0"))
    outputs.upToDateWhen { System.getenv("AURA_LIVE") != "1" }
}
