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
        // Robolectric publishes large runtime artifacts and CI can hit Maven Central
        // download throttling when test workers resolve them concurrently.
        // Prefer the Google-hosted Maven Central mirror for Robolectric only;
        // keep Maven Central as the fallback for all other artifacts.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleMirror"
            content {
                includeGroup("org.robolectric")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "GameHubUltra"
include(":app", ":baseline-profile")
