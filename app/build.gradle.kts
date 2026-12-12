plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    // The app id the stores know (com.mekinial.karte). The code package keeps its old name; users never see it.
    namespace = "com.example.regroup"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mekinial.karte"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        // English only for now; drops other languages bundled by the libraries.
        resourceConfigurations += "en"
    }

    buildTypes {
        release {
            // Shrinks the code and drops unused resources: a smaller download that opens faster.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key only until the store signing key exists (docs/LAUNCH.md).
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    packaging {
        // No phone on Android 8 or later uses these chips; JNA still ships code for them.
        jniLibs.excludes += listOf("lib/mips/**", "lib/mips64/**", "lib/armeabi/**", "lib/x86/**")
    }

    lint {
        // This lifecycle check crashes with Kotlin 2.1 (a lint bug); the app uses no LiveData.
        disable += "NullSafeMutableLiveData"
        // The same Kotlin 2.1 lint bug crashes these Compose checks.
        disable += listOf("RememberInComposition", "FrequentlyChangingValue", "AutoboxingStateCreation")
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
