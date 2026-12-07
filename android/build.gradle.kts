plugins {
    // AGP 9 bundles Kotlin support. The Compose compiler plugin also brings its matching Kotlin Gradle plugin,
    // which raises the built-in Kotlin to the version the Compose 1.13 / Material3 1.5 libraries were built with.
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
