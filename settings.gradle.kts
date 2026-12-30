pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Bloom"
include(":app")
include(":macrobenchmark")

// The watch app itself is NOT a module here: it lives in `wear/`, its own Gradle
// build, because its alpha Wear OS 7 widget stack needs AGP 9.1+ while :app is
// pinned to 9.0.1 to keep matching upstream CI and F-Droid. Build it with
// `cd wear && ./gradlew :widget:assembleRelease`.
//
// What the flag below gates is the *phone* side: the Data Layer bridge in :app,
// which costs a proprietary Play Services dependency. Without the flag :app
// builds exactly as upstream does. Set `bloom.wear=true` in local.properties
// (gitignored) to opt in.
 