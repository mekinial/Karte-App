plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    // Placeholder id: Google Play refuses com.example.*, so rename before publishing.
    namespace = "com.example.regroup"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.regroup"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Ferrostar (turn-by-turn) uses java.time APIs that need desugaring before Android 8.
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.ferrostar.core)
    implementation(libs.okhttp)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Android Auto (Car App Library), navigation category
    implementation(libs.androidx.car.app)
    implementation(libs.androidx.car.app.projected)

    // 3D road map (MapLibre, open source) drawing OpenFreeMap tiles: free, no account or key
    implementation(libs.maplibre.android)
    // Draws the invite QR code (encoder only, no camera).
    implementation(libs.zxing.core)
}

// Ferrostar wants kotlinx-datetime 0.7, which dropped classes the Supabase library (built on 0.6)
// still uses at sign-in. The "0.6.x-compat" build of 0.7 has both, so both libraries work.
configurations.configureEach {
    resolutionStrategy.force("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1-0.6.x-compat")
}
