// Top-level build file. Configuration here applies to all subprojects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover) apply false
}

// Static analysis (review R14). detekt looks at the Kotlin sources of both modules from here; what it already finds is in
// config/detekt/baseline.xml, so only new findings fail. Run: ./gradlew detekt
detekt {
    buildUponDefaultConfig = true
    parallel = true
    baseline = file("config/detekt/baseline.xml")
    config.setFrom(file("config/detekt/detekt.yml"))
    source.setFrom(
        "shared/src/commonMain/kotlin",
        "shared/src/androidMain/kotlin",
        "shared/src/iosMain/kotlin",
        "shared/src/commonTest/kotlin",
        "shared/src/androidHostTest/kotlin",
        "androidApp/src/main/kotlin",
        "access-gate/src/commonMain/kotlin",
        "access-gate/src/androidMain/kotlin",
        "access-gate/src/commonTest/kotlin",
        "access-gate/src/androidHostTest/kotlin",
    )
}
