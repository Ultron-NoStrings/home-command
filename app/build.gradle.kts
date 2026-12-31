import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Local, machine-specific configuration. Copy local.properties.example to local.properties
// (gitignored) and fill in your own device addresses and keys. Nothing secret lives in source.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localProp(name: String, fallback: String): String =
    (localProps.getProperty(name) ?: (project.findProperty(name) as String?) ?: fallback).trim()

fun quoted(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.homecommand.dashboard"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.homecommand.dashboard"
        minSdk = 29
        // Target tablet is arm64-v8a; skip LibVLC's other three ABIs (~150 MB uncompressed).
        ndk { abiFilters += "arm64-v8a" }
        targetSdk = 35
        versionCode = 8
        versionName = "1.7"

        // Optional keys baked in at build time (empty by default; can also be entered in the app's Settings).
        buildConfigField("String", "DEFAULT_PROTECT_KEY", quoted(localProp("PROTECT_API_KEY", "")))
        buildConfigField("String", "DEFAULT_HUE_APP", quoted(localProp("HUE_APP_KEY", "")))
        buildConfigField("String", "DEFAULT_LG_KEY", quoted(localProp("LG_CLIENT_KEY", "")))
        buildConfigField("String", "LUTRON_P12_PASSWORD", quoted(localProp("LUTRON_P12_PASSWORD", "")))

        // Placeholder LAN addresses; override in local.properties or in the app's Settings.
        buildConfigField("String", "DEFAULT_UDM_HOST", quoted(localProp("UDM_HOST", "192.168.1.10")))
        buildConfigField("String", "DEFAULT_HUE_HOST", quoted(localProp("HUE_HOST", "192.168.1.20")))
        buildConfigField("String", "DEFAULT_DENON_HOST", quoted(localProp("DENON_HOST", "192.168.1.30")))
        buildConfigField("String", "DEFAULT_HARMONY_HOST", quoted(localProp("HARMONY_HOST", "192.168.1.40")))
        buildConfigField("String", "DEFAULT_LUTRON_HOST", quoted(localProp("LUTRON_HOST", "192.168.1.50")))
        buildConfigField("String", "DEFAULT_LG_HOST", quoted(localProp("LG_HOST", "192.168.1.60")))
        buildConfigField("String", "LG_MAC_WIFI", quoted(localProp("LG_MAC_WIFI", "00:00:00:00:00:00")))
        buildConfigField("String", "LG_MAC_WIRED", quoted(localProp("LG_MAC_WIRED", "00:00:00:00:00:00")))

        // Weather location (Open-Meteo). Defaults to a generic placeholder location.
        buildConfigField("String", "WEATHER_LAT", quoted(localProp("WEATHER_LAT", "40.7128")))
        buildConfigField("String", "WEATHER_LON", quoted(localProp("WEATHER_LON", "-74.0060")))
        buildConfigField("String", "WEATHER_LABEL", quoted(localProp("WEATHER_LABEL", "Local")))
    }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.videolan.android:libvlc-all:3.7.2")
}
