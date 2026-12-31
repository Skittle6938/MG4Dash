import com.sun.management.OperatingSystemMXBean
import java.lang.management.ManagementFactory

plugins {
    id("com.android.application")
}

android {
    namespace = "app.mg4dash"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.mg4dash"
        minSdk = 28
        // Targets Android 9 like the rest of the system: no background restrictions
        // or runtime permissions to handle for an app with the system uid.
        targetSdk = 28
        versionCode = 396
        versionName = "2.0.0-beta10"
        // A build made outside GitHub's runners is told apart: 1.9.0-dev, which the updater places just below
        // 1.9.0, so that 1.9.0 itself and every later version are still offered to it (docs/RELEASE.md)
        if (System.getenv("CI") == null) versionNameSuffix = "-dev"
        // Safety net trials only (never published): -PcrashTest=once|always builds a MG4Dash whose code "does not load"
        // at start (once: until MG4Dash Rescue has recompiled this install; always: every time); native: a native crash
        // at each start; freezestart: home's main thread blocked before its first frame (freezeboot: only within 5 min of boot); freeze: blocked a minute after
        // it (#193). Empty otherwise.
        buildConfigField("String", "CRASH_TEST", "\"${project.findProperty("crashTest") ?: ""}\"")
    }

    flavorDimensions += "target"
    productFlavors {
        // Car: system uid (src/car/AndroidManifest.xml), real carapi data.
        create("car") {
            dimension = "target"
            buildConfigField("boolean", "MOCK", "false")
            // The head units are 64-bit (Android 9, arm64): Conscrypt's native library for that one only (+2 MB, not +8)
            ndk { abiFilters += "arm64-v8a" }
        }
        // Emulator: same app without the system uid, simulated data.
        create("emulator") {
            dimension = "target"
            applicationIdSuffix = ".emu"
            // Debug key on its release build too, so the shrunk APK installs in an emulator (scripts/r8_smoke.sh)
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "MOCK", "true")
        }
    }

    buildTypes {
        release {
            // R8 (24/11): shrinks the libraries and optimises, keeps every name (app/proguard-rules.pro)
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // Only the app's own languages kept from the libraries' resources (09/12, size pass): the others would show a
    // library's few strings in a language the rest of MG4Dash does not speak
    androidResources {
        localeFilters += listOf("en", "cs", "de", "es", "fr", "it", "nl", "tr", "el", "pt")
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // The screenshot renders and full Robolectric suite require 2 GB per worker JVM (1280 MB risks OOM)
        unitTests.all {
            it.maxHeapSize = "2g"
            // The embedded APKs' versions are checked (EmbeddedApksTest): a new one reruns the tests
            it.inputs.dir("src/car/assets")
            // The suite keeps memory from test to test: recycle worker JVMs periodically to avoid Robolectric OOM
            it.forkEvery = 35L
            // Parallel workers: optional -PtestForks=N override; 2 forks x 2 GB on a 16 GB PC (total/6 GB, max 3),
            // conservative 1..2 forks on 7 GB CI runners to guarantee zero OOM.
            val os = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
            val ci = System.getenv("CI")?.equals("true", ignoreCase = true) == true
            val overrideForks = (project.findProperty("testForks") as? String)?.toIntOrNull()
            it.maxParallelForks = overrideForks?.coerceAtLeast(1) ?: if (ci) {
                minOf(2, (os.freeMemorySize / 2_500_000_000L).toInt()).coerceAtLeast(1)
            } else {
                (os.totalMemorySize / 6_000_000_000L).toInt().coerceIn(1, minOf(3, (os.availableProcessors / 2).coerceAtLeast(1)))
            }
            // The pictures the checks also save (Pictures.kt)
            it.systemProperty("mg4dash.pictures", (project.hasProperty("pictures") || project.hasProperty("allTests")).toString())
            // No test asks a real site (the lyrics of a test song…): a proxy that is not there; Robolectric's own downloads pass
            for (k in listOf("http", "https")) { it.systemProperty("$k.proxyHost", "127.0.0.1"); it.systemProperty("$k.proxyPort", "9") }
            it.systemProperty("http.nonProxyHosts", "localhost|127.*|[::1]|*.maven.org|*.sonatype.org|maven.google.com")
            // Screens rendered to images (category Screenshot): apart, slow (-Pscreenshots: them only; -PallTests: everything)
            it.useJUnit {
                when {
                    project.hasProperty("screenshots") -> includeCategories("app.mg4dash.Screenshot")
                    !project.hasProperty("allTests") -> excludeCategories("app.mg4dash.Screenshot")
                }
            }
        }
    }

    lint {
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi", "ProtectedPermissions", "QueryAllPackagesPermission")
        abortOnError = false
    }
}

dependencies {
    compileOnly(project(":radio-stubs"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("com.google.zxing:core:3.5.4")
    // TLS 1.3 for the speed camera alerter's OpenStreetMap downloads: overpass-api.de no longer accepts TLS 1.2,
    // the newest Android 9 has (radar/Overpass.kt)
    implementation("org.conscrypt:conscrypt-android:2.10.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.6.1")
    // Property-based tests (audit phase 2), called from the JUnit 4 tests
    testImplementation("io.kotest:kotest-property:6.2.6")
}

// No embedded ART profile (assets/dexopt): on the car, the "speed-profile" compilation
// done at install sometimes produced unusable code (ClassNotFoundException at startup).
configurations.all { exclude(group = "androidx.profileinstaller", module = "profileinstaller") }
tasks.configureEach {
    if (name.contains("ArtProfile", ignoreCase = true)) enabled = false
}

apply(from = rootProject.file("gradle/robolectric-offline.gradle.kts"))

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
