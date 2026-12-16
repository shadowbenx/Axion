@file:Suppress("UnstableApiUsage")

plugins {
    id("kizzy.android.application")
    id("kizzy.android.application.compose")
    id("kizzy.android.hilt")
}

android {
    namespace = "com.axionapp.mobile"

    defaultConfig {
        applicationId = "com.axionapp.mobile"
        versionCode = libs.versions.version.code.get().toInt()
        versionName = libs.versions.version.name.get()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }
    // Release signing: values come from the environment (set by the GitHub Actions release workflow).
    signingConfigs {
        create("axionRelease") {
            val keystorePath = System.getenv("AXION_KEYSTORE_FILE")
            if (!keystorePath.isNullOrEmpty()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("AXION_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AXION_KEY_ALIAS") ?: "axion"
                keyPassword = System.getenv("AXION_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isShrinkResources = true
            isMinifyEnabled = true
            if (!System.getenv("AXION_KEYSTORE_FILE").isNullOrEmpty()) {
                signingConfig = signingConfigs.getByName("axionRelease")
            }
        }
    }

    packagingOptions.resources.excludes.add("/META-INF/{AL2.0,LGPL2.1}")

    // Disables dependency metadata when building APKs.
    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        // This is for the signed .apk that we post to GitHub releases
        includeInApk = false
        // Disables dependency metadata when building Android App Bundles.
        // This is for the Google Play Store if we ever decide to publish there
        includeInBundle = true
    }
}
// Google Mobile Ads 24.x bundles Kotlin metadata 2.1.0 (in play-services-ads-api), which the
// project's Kotlin 1.9.23 compiler refuses to load ("binary version of its metadata is 2.1.0,
// expected version is 1.9.0"). AXION only calls the SDK's Java API, so the metadata version check
// is skipped for this module only. The Kotlin, Compose compiler and every other dependency stay
// as they are. Upgrading Kotlin to 2.1+ would remove the need for this flag.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions.freeCompilerArgs += "-Xskip-metadata-version-check"
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:1.9.23")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.23")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.23")
        // Keep coroutine metadata compatible with Kotlin 1.9.23 / Compose compiler 1.5.13.
        // Newer coroutine metadata can crash the older Compose stability inference pass.
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    }
}
dependencies {
    implementation(libs.play.services.ads)
    implementation(libs.unity.ads)
    implementation (projects.domain)
    implementation (projects.theme)
    implementation (projects.featureStartup)
    implementation (projects.featureCrashHandler)
    implementation (projects.featureProfile)
    implementation (projects.featureAbout)
    implementation (projects.featureSettings)
    implementation (projects.featureLogs)
    implementation (projects.featureRpcBase)
    implementation (projects.featureAppsRpc)
    implementation (projects.featureMediaRpc)
    implementation (projects.featureConsoleRpc)
    implementation (projects.featureCustomRpc)
    implementation (projects.featureExperimentalRpc)
    implementation (projects.featureHome)
    implementation (projects.common.preference)
    implementation (projects.common.navigation)

    // Extras
    implementation (libs.app.compat)
    implementation (libs.accompanist.navigation.animation)
    implementation (libs.kotlinx.serialization.json)


    // Material
    implementation (libs.material3)
    implementation (libs.androidx.material)
    implementation (libs.material3.windows.size)
}