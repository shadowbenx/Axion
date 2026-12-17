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
    // Production signing is mandatory. Never silently fall back to the debug key.
    signingConfigs {
        create("axionRelease") {
            val keystorePath = System.getenv("AXION_KEYSTORE_FILE")
                ?.takeIf { it.isNotBlank() }
                ?: throw GradleException("AXION_KEYSTORE_FILE is required for a production release.")
            val keystorePassword = System.getenv("AXION_KEYSTORE_PASSWORD")
                ?.takeIf { it.isNotBlank() }
                ?: throw GradleException("AXION_KEYSTORE_PASSWORD is required for a production release.")
            val releaseAlias = System.getenv("AXION_KEY_ALIAS") ?: "axion"
            if (releaseAlias != "axion") {
                throw GradleException("The AXION production signing alias must be 'axion'.")
            }
            storeFile = file(keystorePath)
            storePassword = keystorePassword
            keyAlias = releaseAlias
            keyPassword = keystorePassword
        }
    }
    buildTypes {
        release {
            isShrinkResources = true
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("axionRelease")
        }
    }

    packagingOptions.resources.excludes.add("/META-INF/{AL2.0,LGPL2.1}")

    // Disables dependency metadata when building APKs.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
    }
}
configurations.all {
    resolutionStrategy {
        // Keep the Kotlin runtime aligned with the Kotlin 2.2.0 compiler used by this build.
        force("org.jetbrains.kotlin:kotlin-stdlib:2.2.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.2.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.2.0")
        // Keep the existing coroutine runtime pinned until its separate upgrade is tested.
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    }
}
dependencies {
    implementation(libs.levelplay.mediation)
    implementation(libs.levelplay.unity.adapter)
    implementation(projects.domain)
    implementation(projects.theme)
    implementation(projects.featureStartup)
    implementation(projects.featureCrashHandler)
    implementation(projects.featureProfile)
    implementation(projects.featureAbout)
    implementation(projects.featureSettings)
    implementation(projects.featureLogs)
    implementation(projects.featureRpcBase)
    implementation(projects.featureAppsRpc)
    implementation(projects.featureMediaRpc)
    implementation(projects.featureConsoleRpc)
    implementation(projects.featureCustomRpc)
    implementation(projects.featureExperimentalRpc)
    implementation(projects.featureHome)
    implementation(projects.common.preference)
    implementation(projects.common.navigation)

    implementation(libs.app.compat)
    implementation(libs.accompanist.navigation.animation)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.material3)
    implementation(libs.androidx.material)
    implementation(libs.material3.windows.size)
}
