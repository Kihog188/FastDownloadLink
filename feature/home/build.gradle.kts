plugins {
    id("fdv.android.feature")
}

android {
    namespace = "com.fdv.videodownloader.feature.home"
}

dependencies {
    implementation(libs.androidx.activity.compose) // rememberLauncherForActivityResult
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
}
