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
                includeGroup("org.hamcrest")
                includeGroup("org.jspecify")
                includeGroup("com.google.auto.value")
                includeGroup("org.ow2")
                includeGroup("org.ow2.asm")
                includeGroup("org.conscrypt")
                includeGroup("org.yaml")
                includeGroup("com.google.testparameterinjector")
                includeGroup("org.objenesis")
                includeGroup("com.squareup")
                includeGroup("com.google.code.findbugs")
                includeGroup("com.almworks.sqlite4java")
                // sqlite4java inherits this parent POM; mirror it too to avoid Central 429 fallback.
                includeGroup("org.sonatype.oss")
                includeGroup("org.jacoco")
                includeGroup("com.ibm.icu")
                includeGroup("com.google.errorprone")
                includeGroup("com.google.j2objc")
                // Sentry runtime pulls Epitaph; avoid Maven Central 429s across parallel shards.
                includeGroup("com.abovevacant")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "GameHubUltra"
include(":app", ":baseline-profile")
