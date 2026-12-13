import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kotlin.serialization)
}

// Convoy logic shared by the Android app and the iPhone app.
// iPhone builds need a Mac; on Windows only the Android side is built.
kotlin {
    // AGP 9 builds the Android side of a multiplatform module with its own plugin (one variant).
    android {
        namespace = "com.example.regroup.shared"
        compileSdk = 37
        minSdk = 26
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
        // The JVM tests (src/androidHostTest and commonTest), as the old unit tests were.
        withHostTest {
            isReturnDefaultValues = true
        }
    }

    val xcf = XCFramework("Shared")
    listOf(iosX64(), iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            // The backend (docs/BACKEND.md): sign-in, meets and RSVPs, and live convoy channels.
            implementation(project.dependencies.platform(libs.supabase.bom))
            implementation(libs.supabase.auth)
            implementation(libs.supabase.postgrest)
            implementation(libs.supabase.realtime)
            // The plain settings supabase-kt kept the session in; SessionStore.kt moves it to encrypted storage.
            implementation(libs.multiplatform.settings.noarg)
            // Dates in local time (Past drives). Instant and Clock come from kotlin.time.
            implementation(libs.kotlinx.datetime)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
        }
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// The Android plugin for multiplatform modules names the JVM test task testAndroidHostTest.
// Keeps the old name working for CI, docs/BACKEND.md and habit, --tests included.
abstract class HostTestAlias : DefaultTask() {
    @get:Internal
    @get:Option(option = "tests", description = "Runs only the matching tests, as testAndroidHostTest --tests does.")
    abstract val tests: ListProperty<String>
}

val testAlias = tasks.register<HostTestAlias>("testDebugUnitTest") {
    group = "verification"
    description = "Runs the shared code's JVM tests (same as testAndroidHostTest)."
    dependsOn("testAndroidHostTest")
}

// Command-line options are known only once the tasks to run are chosen.
gradle.taskGraph.whenReady {
    if (!hasTask(testAlias.get())) return@whenReady
    val patterns = testAlias.get().tests.get()
    if (patterns.isNotEmpty()) {
        tasks.named<Test>("testAndroidHostTest").get().filter.setIncludePatterns(*patterns.toTypedArray())
    }
}
