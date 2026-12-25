import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Passing Cloudflare Access with a service token. No app code in here: another app can take the module as it is.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.kover)
}

kotlin {
    android {
        namespace = "app.tinkerspark.accessgate"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = 26
        withHostTest {}
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        androidMain.dependencies {
            // Brings OkHttp, for the interceptor the media player's own client uses.
            api(libs.ktor.client.okhttp)
        }
    }
}
