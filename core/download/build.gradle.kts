plugins {
    id("fdv.android.library")
    id("fdv.hilt")
}

android {
    namespace = "com.fdv.videodownloader.core.download"
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.common)
    implementation(projects.core.data)
    implementation(projects.core.engine)

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
}
