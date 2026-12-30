pluginManagement {
    repositories {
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

rootProject.name = "ouro-ui-android"
include(":ouro-actions", ":ouro-hx", ":ouro-app", ":ouro-feel", ":samples:list", ":samples:shop")
