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
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":shared"))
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

    // OpenStreetMap tiles for the phone map: no API key needed for a prototype
    implementation(libs.osmdroid)
    // Draws the invite QR code (encoder only, no camera).
    implementation(libs.zxing.core)
}
