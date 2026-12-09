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
        // CI test shards resolve many Maven Central artifacts concurrently. Prefer
        // Google's hosted Maven Central mirror for all Central groups to avoid HTTP 429s.
        // Keep the official Central endpoint as a fallback if the mirror is unavailable.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleMirror"
        }
        mavenCentral()
    }
}

rootProject.name = "GameHubUltra"
include(":app", ":baseline-profile")
