plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.carcam.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.carcam.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 38
        versionName = "0.38"
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media3:media3-muxer:1.8.0")
    implementation("androidx.media3:media3-common:1.8.0")
    implementation("com.herohan:UVCAndroid:1.0.13")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    testImplementation("junit:junit:4.13.2")
    // Android's JSON classes are empty shells in tests on the PC.
    testImplementation("org.json:json:20240303")
}
