plugins {
    id("fdv.android.library")
    id("fdv.hilt")
}

android {
    namespace = "com.fdv.videodownloader.core.common"
}

dependencies {
    api(projects.core.model)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
}
