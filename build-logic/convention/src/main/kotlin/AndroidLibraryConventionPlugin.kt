import com.android.build.api.dsl.LibraryExtension
import com.fdv.buildlogic.configureKotlinAndroid
import com.fdv.buildlogic.lib
import com.fdv.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")
            pluginManager.apply("org.jetbrains.kotlin.android")

            extensions.configure<LibraryExtension> {
                configureKotlinAndroid(this)
            }

            dependencies {
                "testImplementation"(libs.lib("junit4"))
                "testImplementation"(libs.lib("mockk"))
                "testImplementation"(libs.lib("turbine"))
                "testImplementation"(libs.lib("kotlinx-coroutines-test"))
                "androidTestImplementation"(libs.lib("androidx-test-ext-junit"))
                "androidTestImplementation"(libs.lib("androidx-test-runner"))
            }
        }
    }
}
