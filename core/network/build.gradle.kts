plugins {
    id("fdv.android.library")
    id("fdv.hilt")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.fdv.videodownloader.core.network"
}

dependencies {
    implementation(projects.core.common) // @Dispatcher(IO)
    // OkHttpClient is part of the Hilt graph consumed by core:data.
    api(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
}
