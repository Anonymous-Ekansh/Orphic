plugins {
    id("com.android.application")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "org.aura.player"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.aura.player"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"
        val contact = providers.gradleProperty("auraSupportEmail").get()
        require(contact.matches(Regex("[a-zA-Z0-9_.+-]+@[a-zA-Z0-9.-]+")))
        buildConfigField("String", "SUPPORT_EMAIL", "\"$contact\"")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":ui"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.9.1")
    implementation("androidx.compose.runtime:runtime:1.8.2")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-session:1.7.1")
    implementation("io.insert-koin:koin-core:4.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")
    implementation("io.ktor:ktor-client-okhttp:3.1.3")
}
