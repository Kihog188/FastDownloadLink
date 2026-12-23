plugins {
    id("fdv.android.library")
    id("fdv.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.fdv.videodownloader.core.engine"
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.common)

    // The only module allowed to depend on youtubedl-android.
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
}
