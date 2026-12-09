plugins {
    id("com.android.application")
}

// MG4Dash Rescue: small separate system app (Java, no dependencies) that restores a working home
// if MG4Dash no longer starts. Signed with the platform key then embedded in MG4Dash (assets of the
// car version), which installs it itself.
android {
    namespace = "app.mg4dash.rescue"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.mg4dash.rescue"
        minSdk = 28
        targetSdk = 28
        versionCode = 19
        versionName = "1.15"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    lint {
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi", "ProtectedPermissions")
        abortOnError = false
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

// Failing tests in full in the CI log (the build runs with -q)
tasks.withType<Test>().configureEach {
    // The property tests' size and seed, given with -PrescueCases=… -PrescueSeed=… (10 000 cases, a fixed seed otherwise)
    project.findProperty("rescueCases")?.let { systemProperty("rescue.cases", it.toString()) }
    project.findProperty("rescueSeed")?.let { systemProperty("rescue.seed", it.toString()) }
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = false
    }
}

apply(from = rootProject.file("gradle/robolectric-offline.gradle.kts"))

// Plain Java: the Kotlin library the build tools add on their own (AGP 9) is kept out of the APK (2.3 MB instead of 37 KB)
configurations.matching { it.name == "releaseRuntimeClasspath" }.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
}
