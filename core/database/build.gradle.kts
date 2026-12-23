plugins {
    id("fdv.android.library")
    id("fdv.hilt")
    alias(libs.plugins.room)
}

android {
    namespace = "com.fdv.videodownloader.core.database"
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(projects.core.model)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    androidTestImplementation(libs.androidx.room.testing)
}
