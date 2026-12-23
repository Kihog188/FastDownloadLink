plugins {
    id("fdv.android.library")
    id("fdv.hilt")
}

android {
    namespace = "com.fdv.videodownloader.core.domain"
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.data)
    implementation(libs.kotlinx.coroutines.core)
}
