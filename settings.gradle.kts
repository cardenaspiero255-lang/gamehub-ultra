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
        // Robolectric's artifacts use the mirror without changing its repository scope.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleRobolectricMirror"
            content {
                includeGroup("org.robolectric")
            }
        }
        // Maven Central can throttle concurrent CI test shards. Mirror the affected
        // test-runtime groups explicitly, while keeping the official endpoint as fallback.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleTestDependenciesMirror"
            content {
                includeGroup("org.jetbrains.kotlin")
                includeGroup("org.jetbrains.kotlinx")
                includeGroup("org.mockito")
                includeGroup("junit")
                includeGroup("org.bouncycastle")
                includeGroup("net.bytebuddy")
                includeGroup("com.google.guava")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "GameHubUltra"
include(":app", ":baseline-profile")
