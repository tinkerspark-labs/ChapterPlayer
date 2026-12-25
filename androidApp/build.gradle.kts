plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Debug builds carry a number that goes up on every install to a phone (scripts/install-debug.sh), so the About page shows
// which build is on the phone. It lives in the home folder, so every worktree shares one counter; 0 when there is none.
val debugBuildNumber: String = File(System.getProperty("user.home"), ".chapterplayer-debug-build")
    .takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() } ?: "0"

// Release signing (review R12): the keystore and its passwords come from the environment (CHAPTERPLAYER_KEYSTORE_FILE,
// _KEYSTORE_PASSWORD, _KEY_ALIAS, _KEY_PASSWORD) or the Gradle properties chapterplayer.keystore_file and so on, never from
// the repo. When any is missing the release build stays unsigned: CI's check build and a fresh clone work as before.
fun signingValue(name: String): String? =
    System.getenv("CHAPTERPLAYER_$name")?.takeIf { it.isNotBlank() }
        ?: findProperty("chapterplayer.${name.lowercase()}")?.toString()?.takeIf { it.isNotBlank() }
val releaseKeystoreFile = signingValue("KEYSTORE_FILE")
val releaseKeystorePassword = signingValue("KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("KEY_ALIAS")
val releaseKeyPassword = signingValue("KEY_PASSWORD")
val signingParts = listOf(releaseKeystoreFile, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword)
val canSignRelease = signingParts.all { it != null }
if (!canSignRelease && signingParts.any { it != null }) {
    logger.warn("Release signing is only partly set (all four CHAPTERPLAYER_KEYSTORE_FILE, _KEYSTORE_PASSWORD, _KEY_ALIAS and _KEY_PASSWORD are needed): the release build will be unsigned.")
}

android {
    namespace = "com.chapterplayer"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.tinkerspark.chapterplayer"
        minSdk = 26
        targetSdk = 36
        versionCode = 26
        versionName = "0.5.22"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = file(releaseKeystoreFile!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug.$debugBuildNumber"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        // New problems fail the build; what already existed is in lint-baseline.xml.
        baseline = file("lint-baseline.xml")
        abortOnError = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":access-gate"))

    implementation(libs.activity.compose)
    implementation(libs.core.ktx)

    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // Koin starts in the application class.
    implementation(project.dependencies.platform(libs.koin.bom))
    implementation(libs.koin.core)
    implementation(libs.koin.android)

    // The emulator smoke test (src/androidTest) drives the app through its screens.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.uiautomator)
}
