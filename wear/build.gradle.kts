// Root of the standalone Wear OS build. See settings.gradle.kts for why this is
// a separate build rather than a module of the phone app.
plugins {
    alias(libs.plugins.android.application.wear) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
