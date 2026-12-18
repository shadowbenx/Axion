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
        val discordClientId = providers.gradleProperty("DISCORD_CLIENT_ID")
            .orElse(providers.environmentVariable("DISCORD_CLIENT_ID"))
            .getOrElse("YOUR_DISCORD_CLIENT_ID")
        buildConfigField("String", "DISCORD_CLIENT_ID", "\"$discordClientId\"")
        manifestPlaceholders["discordRedirectScheme"] = "discord-$discordClientId"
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
configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlin:kotlin-stdlib:2.3.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.3.0")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.3.0")
        // Keep the existing coroutine runtime pinned until its separate upgrade is tested.
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    }
}
dependencies {
    implementation(libs.levelplay.mediation)
    implementation(libs.levelplay.unity.adapter)
    implementation(libs.levelplay.applovin.adapter)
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