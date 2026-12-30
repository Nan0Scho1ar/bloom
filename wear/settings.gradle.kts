// Standalone Gradle build for the Wear OS companion.
//
// Deliberately NOT a module of the root build: the Wear OS 7 widget stack drags
// in Compose 1.12 / AGP 9.1+, while :app is pinned to AGP 9.0.1 so its release
// APK keeps matching upstream CI and F-Droid's reproducible build. Splitting the
// builds means the watch app can move independently and :app never shifts.
//
// The two apps share no Kotlin at all — only an applicationId, a signing key and
// the Data Layer message schema. That is the entire coupling.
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

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
    // One catalog for both builds, so a version bump happens in exactly one file.
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "BloomWear"
include(":widget")
