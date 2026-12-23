import com.fdv.buildlogic.lib
import com.fdv.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/** feature:* modules: Compose UI + ViewModel + Hilt + type-safe navigation. */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("fdv.android.library")
            pluginManager.apply("fdv.android.compose")
            pluginManager.apply("fdv.hilt")
            pluginManager.apply("org.jetbrains.kotlin.plugin.serialization")

            dependencies {
                "implementation"(project(":core:model"))
                "implementation"(project(":core:common"))
                "implementation"(project(":core:designsystem"))
                "implementation"(project(":core:domain"))
                "implementation"(project(":core:data"))

                "implementation"(libs.lib("androidx-compose-material3"))
                "implementation"(libs.lib("androidx-compose-material-icons-core"))
                "implementation"(libs.lib("androidx-lifecycle-runtime-compose"))
                "implementation"(libs.lib("androidx-lifecycle-viewmodel-compose"))
                "implementation"(libs.lib("androidx-navigation-compose"))
                "implementation"(libs.lib("androidx-hilt-navigation-compose"))
                "implementation"(libs.lib("kotlinx-serialization-json"))

                "androidTestImplementation"(libs.lib("androidx-navigation-testing"))
            }
        }
    }
}
