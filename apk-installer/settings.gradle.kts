pluginManagement {
    repositories {
        // Exact marker is published in Maven Central. Do not probe Google or
        // the plugin portal for this coordinate; keep the original version pin.
        exclusiveContent {
            forRepository { mavenCentral() }
            filter {
                includeModule("org.jetbrains.kotlin.plugin.compose",
                    "org.jetbrains.kotlin.plugin.compose.gradle.plugin")
            }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "GoreeCloudApkInstaller"
include(":app", ":gc-ui-compose")
