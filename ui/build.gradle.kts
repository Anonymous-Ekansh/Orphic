plugins {
    kotlin("multiplatform")
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}
kotlin {
    jvmToolchain(17)
    androidTarget()
    sourceSets.commonMain.dependencies {
        api(project(":shared"))
        implementation(compose.material3)
        implementation("org.jetbrains.compose.ui:ui-backhandler:1.8.2")
        implementation(compose.components.resources)
        implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    }
}
compose.resources {
    packageOfResClass = "org.aura.resources"
    customDirectory("commonMain", provider { rootProject.layout.projectDirectory.dir("core/designsystem/src/commonMain/composeResources") })
}
android {
    namespace = "org.aura.ui"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
