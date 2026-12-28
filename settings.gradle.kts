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

rootProject.name = "OberTV"

include(
    ":core-protocol",
    ":core-protocol:adapter-oberon",
    ":android-tv-app",
    ":android-tv-app:input",
    ":android-tv-app:service",
    ":android-tv-app:ui-tv",
)
