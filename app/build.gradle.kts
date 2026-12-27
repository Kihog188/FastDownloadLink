import com.android.build.api.variant.FilterConfiguration
import java.util.Properties

plugins {
    id("fdv.android.application")
    id("fdv.android.compose")
    id("fdv.hilt")
    alias(libs.plugins.kotlin.serialization)
}

// Base version. The final versionCode of each ABI APK is base * 10 + abiCode (see abiVersionCodes below).
val fdvVersionCode = 4
val fdvVersionName = "1.2.0"

// Release signing. Values come from keystore.properties at the repo root (local builds, never committed)
// or from environment variables (CI). When neither is complete, the release build is produced unsigned.
private val keystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

private fun signingValue(propKey: String, envKey: String): String? =
    keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

private val releaseStoreFile = signingValue("storeFile", "FDV_KEYSTORE_FILE")
private val releaseStorePassword = signingValue("storePassword", "FDV_KEYSTORE_PASSWORD")
private val releaseKeyAlias = signingValue("keyAlias", "FDV_KEY_ALIAS")
private val releaseKeyPassword = signingValue("keyPassword", "FDV_KEY_PASSWORD")
private val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
    .all { it != null } && file(releaseStoreFile!!).isFile

android {
    namespace = "com.fdv.videodownloader"

    defaultConfig {
        applicationId = "com.fdv.videodownloader"
        versionCode = fdvVersionCode
        versionName = fdvVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release") else null
        }
    }

    // One APK per ABI. GitHub Releases publishes arm64-v8a and armeabi-v7a; x86_64 is for the emulator.
    // Do not also set ndk.abiFilters: AGP rejects abiFilters together with ABI splits.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    packaging {
        // Required by youtubedl-android: native libs must be extracted to disk (extractNativeLibs=true).
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    // Library texts must not show up in a language the app itself does not have.
    androidResources {
        localeFilters += listOf("en", "vi")
    }

    buildFeatures {
        buildConfig = true
    }
}

if (!hasReleaseSigning) {
    logger.info("Release signing not configured: keystore.properties / FDV_KEYSTORE_* missing, release APK will be unsigned.")
}

private val abiVersionCodes = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86_64" to 3)

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val abi = output.filters
                .find { it.filterType == FilterConfiguration.FilterType.ABI }
                ?.identifier
            val abiCode = abiVersionCodes[abi]
            if (abiCode != null) {
                output.versionCode.set(fdvVersionCode * 10 + abiCode)
            }
        }
    }
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.common)
    implementation(projects.core.designsystem)
    implementation(projects.core.data)
    implementation(projects.core.domain)
    implementation(projects.core.download)

    implementation(projects.feature.home)
    implementation(projects.feature.downloads)
    implementation(projects.feature.settings)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.hilt.android.testing)
}
