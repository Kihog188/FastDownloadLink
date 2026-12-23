plugins {
    id("fdv.android.library")
    id("fdv.android.compose")
}

android {
    namespace = "com.fdv.videodownloader.core.designsystem"
}

dependencies {
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.material.icons.core)
    api(libs.androidx.compose.ui)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
