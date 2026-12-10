// Top-level build file. Plugin versions are pinned in gradle/libs.versions.toml.
plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 provides built-in Kotlin support; declaring the Compose compiler plugin here
    // aligns the Kotlin Gradle Plugin to the same pinned Kotlin version.
    alias(libs.plugins.kotlin.compose) apply false
}
