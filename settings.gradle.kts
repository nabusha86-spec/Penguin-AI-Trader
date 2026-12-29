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

rootProject.name = "PenguinAITrader"
include(
    ":app",
    ":ui",
    ":overlay",
    ":capture",
    ":image",
    ":ai",
    ":analysis",
    ":statistics",
)
