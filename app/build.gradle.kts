import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Single source of truth for the version. versionCode is derived (X.Y.Z → X*10000 + Y*100 + Z) so every
// release automatically increases it; Android refuses updates whose versionCode isn't higher.
val appVersion = "0.7.5"
val appVersionCode = appVersion.split('.').map(String::toInt).let { (x, y, z) -> x * 10_000 + y * 100 + z }

// Release signing: keystore.properties (gitignored) or NEXUS_* env vars. Absent → unsigned release APK.
val signingProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
fun signingValue(key: String, env: String): String? = signingProps.getProperty(key) ?: System.getenv(env)

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

android {
    namespace = "com.nexus.player"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fitzy.nexusplayer"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersion
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // media-engine.md ABIs; keeps FFmpeg/libmpv natives small
        // whisper.cpp (AI subtitles) is built for arm64-v8a only; on 32-bit devices WhisperNative.available is false and the feature stays hidden.
        externalNativeBuild { cmake { abiFilters += listOf("arm64-v8a") } }
        // Public GitHub App client id (device flow), set in gradle.properties; empty saves reports on the device instead.
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"${(project.findProperty("nexusGithubClientId") as String?) ?: ""}\"")
    }
    signingConfigs {
        create("release") {
            signingValue("storeFile", "NEXUS_KEYSTORE")?.let { storeFile = rootProject.file(it) }
            storePassword = signingValue("storePassword", "NEXUS_KEYSTORE_PASSWORD")
            keyAlias = signingValue("keyAlias", "NEXUS_KEY_ALIAS")
            keyPassword = signingValue("keyPassword", "NEXUS_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            if (signingValue("storeFile", "NEXUS_KEYSTORE") != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true; unitTests.isIncludeAndroidResources = true }
}

dependencies {
    val media3 = "1.11.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("io.github.anilbeesetti:nextlib-media3ext:1.11.1-0.19.0") // FFmpeg AC3/EAC3/DTS/TrueHD software audio (GPL-3.0, accepted by owner 2026-12-06); used for speed ≠ 1× / Passthrough Off

    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    implementation("androidx.datastore:datastore-preferences:1.1.7") // NexusThemeManager
    implementation("androidx.work:work-runtime:2.10.0") // MemoryReaper (SPEC §17)

    val room = "2.8.4"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    val ktor = "3.3.3" // not 3.5.x: Kotlin 2.2.21 compatibility of newer lines unchecked (SPEC §24)
    implementation("io.ktor:ktor-server-cio:$ktor")
    implementation("io.ktor:ktor-server-websockets:$ktor")
    implementation("io.ktor:ktor-client-cio:$ktor")
    implementation("io.ktor:ktor-client-websockets:$ktor")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.withType<Test> { testLogging { events("passed", "failed") } }

// Copies the debug APK to <root>/apk/ (gitignored) for sharing outside build/.
tasks.register<Copy>("exportApk") {
    dependsOn("assembleDebug")
    from(layout.buildDirectory.dir("outputs/apk/debug")) { include("*.apk") }
    into(rootProject.layout.projectDirectory.dir("apk"))
    rename { "nexus-player-debug.apk" }
}
