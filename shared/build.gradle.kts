plugins {
    kotlin("multiplatform")
    kotlin("plugin.serialization")
    id("com.android.library")
    id("app.cash.sqldelight")
}

kotlin {
    jvmToolchain(17)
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
            // Last Java-only extractor before the 2.5 metadata migration in 0.27.2.
            implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
            implementation("io.ktor:ktor-client-okhttp:3.1.3")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        androidMain.dependencies {
            api("app.cash.sqldelight:android-driver:2.1.0")
            // 34.13+ ships Auth metadata newer than this project's Kotlin/Android lint.
            implementation(project.dependencies.platform("com.google.firebase:firebase-bom:34.12.0"))
            implementation("com.google.firebase:firebase-auth")
            implementation("com.google.firebase:firebase-firestore")
            // NewPipe uses protobuf-javalite 4.36, which owns DescriptorProtos.
            // Firestore's older transitive 18.x packages a second copy.
            implementation("com.google.firebase:protolite-well-known-types:19.0.0")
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
