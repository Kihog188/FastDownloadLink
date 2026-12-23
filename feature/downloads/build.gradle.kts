plugins {
    id("fdv.android.feature")
}

android {
    namespace = "com.fdv.videodownloader.feature.downloads"
}

dependencies {
    implementation(libs.androidx.activity.compose) // rememberLauncherForActivityResult
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
}
