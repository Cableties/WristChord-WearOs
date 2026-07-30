plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.mobilewristchord"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.wristchord"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    // Generic androidx.compose.ui artifacts — same group on phone and
    // watch, so reusing the aliases already defined for the watch module.
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.ui)
    implementation(libs.ui.graphics)
    implementation(libs.ui.tooling.preview)
    debugImplementation(libs.ui.tooling)

    // Phone-specific Material3 — NOT the same artifact as the watch's
    // libs.compose.material3, which points at androidx.wear.compose instead.
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.4")

    // The Empty Views Activity template's themes.xml declares a parent
    // theme (Theme.Material3.DayNight.NoActionBar) that comes from this
    // classic View-system library, not from Compose's material3 above —
    // needed even though the actual UI is all Compose.
    implementation("com.google.android.material:material:1.12.0")

    // Data Layer sync to the watch
    implementation(libs.play.services.wearable)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Backend networking — same contract the watch talks to
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-moshi:2.11.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")
}