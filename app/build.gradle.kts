plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Every GitHub build gets a higher version number. Fire TV only refreshes an app's home-screen
// banner/icon when the version number goes up, and it also shows which build is installed.
val buildNumber: Int = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.plus(100) ?: 1

android {
    namespace = "app.reelbox.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.goldtv.tv"
        minSdk = 22          // Fire TV Stick (Fire OS 5) and newer
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
    }

    // One fixed key for every build (Android Studio and GitHub), so a new APK installs
    // over the old one on the Fire Stick without uninstalling. This key is public on purpose
    // (sideload-only app): only install GoldTv APKs from this repo's Releases page.
    signingConfigs {
        create("goldtv") {
            storeFile = rootProject.file("signing/goldtv.jks")
            storePassword = "goldtvkey"
            keyAlias = "goldtv"
            keyPassword = "goldtvkey"
        }
    }
    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("goldtv")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("goldtv")
        }
    }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}

val media3 = "1.5.0"

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // FFmpeg audio decoder (DTS, AC3, E-AC3, TrueHD) so these play even over Bluetooth.
    // Prebuilt by the Jellyfin project. If Gradle can't find this version, check
    // https://central.sonatype.com/artifact/org.jellyfin.media3/media3-ffmpeg-decoder
    // for the build matching the media3 version above, or delete the line: the app still compiles.
    // "1.5.0+" = newest Jellyfin build made for media3 1.5.0 (their versions look like 1.5.0+1).
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
}
