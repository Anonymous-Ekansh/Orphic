plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.library")
    id("app.cash.sqldelight")
}

kotlin {
    jvmToolchain(17)
    // NewPipeExtractor 0.27.2 ships Kotlin 2.5 metadata; its JVM bytecode runs on Kotlin 2.1.
    compilerOptions { freeCompilerArgs.add("-Xskip-metadata-version-check") }
    androidTarget()
    jvm()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmCommon") {
                withAndroidTarget()
                withJvm()
            }
        }
    }
    sourceSets {
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            api("io.ktor:ktor-client-core:3.1.3")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        named("jvmCommonMain").dependencies {
            implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2") {
                // NPE 0.27.2 declares Kotlin 2.5 stdlib; this project compiles with Kotlin 2.1.
                exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
            }
            implementation("io.ktor:ktor-client-okhttp:3.1.3")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        androidMain.dependencies {
            api("app.cash.sqldelight:android-driver:2.1.0")
            implementation(project.dependencies.platform("com.google.firebase:firebase-bom:35.3.0"))
            implementation("com.google.firebase:firebase-auth")
            implementation("com.google.firebase:firebase-firestore")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
        }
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

// Network contracts are opt-in and never run as part of check or jvmTest.
val livePattern = "**/Live*Test.class"
val offlineTests = tasks.named<Test>("jvmTest") { exclude(livePattern) }
tasks.register<Test>("liveProviderTest") {
    group = "verification"
    description = "Check provider metadata over HTTPS without fetching audio"
    val compiled = offlineTests.get()
    testClassesDirs = compiled.testClassesDirs
    classpath = compiled.classpath
    include(livePattern)
    outputs.upToDateWhen { false }
    testLogging.showStandardStreams = true
}
