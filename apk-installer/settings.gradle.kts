pluginManagement {
    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "org.jetbrains.kotlin.plugin.compose" && requested.version == "2.2.10") {
                useModule("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.2.10")
            }
        }
    }
    repositories {
        exclusiveContent {
            forRepository { mavenCentral() }
            filter {
                includeModule("org.jetbrains.kotlin", "compose-compiler-gradle-plugin")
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
