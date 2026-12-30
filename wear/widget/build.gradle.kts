import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application.wear)
    alias(libs.plugins.kotlin.compose)
}

// Read from the phone app's gradle.properties so watch and phone always ship the
// same version. The Data Layer pairs on package name + signing key; a mismatched
// versionCode is a well-known red herring when diagnosing a peer that "isn't there".
// Hoisted out of `android { }` because `java` resolves to Gradle's own extension
// inside that scope and shadows the package.
val phoneProps = Properties().apply {
    rootDir.resolve("../gradle.properties").inputStream().use { load(it) }
}

// Release signing from the same environment variables the phone build reads, so
// one `source ~/.android/bloom-signing.env` signs both halves with one key.
// This is not cosmetic: the Data Layer refuses to pair a phone and a watch app
// unless they share a package name *and* a signing certificate, so a watch APK
// signed with a different key (or left unsigned) produces a link that silently
// never forms — no error, just a widget that waits forever.
val signingEnv: Map<String, String>? = run {
    val path = System.getenv("SIGNING_KEYSTORE_PATH")?.takeIf { it.isNotBlank() } ?: return@run null
    val alias = System.getenv("SIGNING_KEY_ALIAS").orEmpty()
    if (!File(path).exists() || alias.isBlank()) {
        logger.warn("Wear release signing disabled: keystore or alias missing. Building unsigned.")
        return@run null
    }
    mapOf(
        "path" to path,
        "storePassword" to System.getenv("SIGNING_STORE_PASSWORD").orEmpty(),
        "alias" to alias,
        "keyPassword" to System.getenv("SIGNING_KEY_PASSWORD").orEmpty(),
    )
}

// The Wear OS companion. Quarantined from :app on purpose: the Wear OS 7 widget
// stack compiles against SDK 37 and is alpha end to end, while :app stays on
// compileSdk 36 so its release APK keeps matching upstream/F-Droid builds.
// Nothing here is on :app's compile path — the two talk only over the Data
// Layer, so the coupling is the message schema in WearProtocol.kt, not Kotlin.
android {
    namespace = "com.rrajath.grove.wear"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // MUST match the phone app's applicationId: the Data Layer only pairs a
        // phone and a watch app sharing a package name *and* a signing key.
        applicationId = "com.rrajath.grove"
        minSdk = 33
        targetSdk = 37
        versionCode = phoneProps.getProperty("versionCode").toInt()
        versionName = phoneProps.getProperty("versionName")
    }

    signingConfigs {
        create("release") {
            signingEnv?.let {
                storeFile = File(it.getValue("path"))
                storePassword = it.getValue("storePassword")
                keyAlias = it.getValue("alias")
                keyPassword = it.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Mirrors :app's suffix, so a debug watch build pairs with a debug
            // phone build rather than silently failing to find its peer.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            if (signingEnv != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    testImplementation(libs.junit)
    // DataMap's toByteArray/fromByteArray reach into Android runtime internals
    // (libcore.io.Memory), which a plain JVM test does not have. Same reason
    // :app runs its parser/index tests under Robolectric.
    testImplementation(libs.robolectric)

    implementation(libs.glance.wear)
    implementation(libs.glance.wear.core)
    implementation(libs.compose.remote.creation)
    implementation(libs.compose.remote.core)
    implementation(libs.wear.remote.material3)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.android)
    // Awaits the Data Layer's Task API as suspend functions.
    implementation(libs.kotlinx.coroutines.play.services)
}
