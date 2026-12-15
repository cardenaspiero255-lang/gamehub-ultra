import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.plugins.JacocoTaskExtension
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Supabase Edge Function endpoint doubles as the native WebView OAuth callback.
const val defaultEpicOAuthRedirectUri =
    "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange"

val epicAuthBackendUrl = providers.environmentVariable("EPIC_AUTH_BACKEND_URL")
    .orElse(providers.gradleProperty("EPIC_AUTH_BACKEND_URL"))
    .map { it.ifBlank { defaultEpicOAuthRedirectUri } }
    .orElse(defaultEpicOAuthRedirectUri)
    .get()

// Non-secret values registered in the Epic Developer Portal; never ship a client secret.
val epicOAuthClientId = providers.environmentVariable("EPIC_OAUTH_CLIENT_ID")
    .orElse(providers.gradleProperty("EPIC_OAUTH_CLIENT_ID"))
    .orElse("")
    .get()
// The same literal is registered in Epic and stored as EPIC_REDIRECT_URI in Supabase.
val epicOAuthRedirectUri = providers.environmentVariable("EPIC_OAUTH_REDIRECT_URI")
    .orElse(providers.gradleProperty("EPIC_OAUTH_REDIRECT_URI"))
    .map { it.ifBlank { defaultEpicOAuthRedirectUri } }
    .orElse(defaultEpicOAuthRedirectUri)
    .get()

val supabaseUrl = providers.environmentVariable("SUPABASE_URL")
    .orElse(providers.gradleProperty("SUPABASE_URL"))
    .orElse("")
    .get()

val supabasePublishableKey = providers.environmentVariable("SUPABASE_PUBLISHABLE_KEY")
    .orElse(providers.gradleProperty("SUPABASE_PUBLISHABLE_KEY"))
    .orElse("")
    .get()

val sentryDsn = providers.environmentVariable("SENTRY_DSN")
    .orElse(providers.gradleProperty("SENTRY_DSN"))
    .orElse("")
    .get()

val sentryRelease = providers.environmentVariable("SENTRY_RELEASE")
    .orElse(providers.gradleProperty("SENTRY_RELEASE"))
    .orElse("")
    .get()

val sentryMappingUploadEnabled = providers.environmentVariable("SENTRY_ENABLE_MAPPING_UPLOAD")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)

val gameHubEnableUnitTestCoverage = providers
    .environmentVariable("GAMEHUB_ENABLE_UNIT_TEST_COVERAGE")
    .map { it.equals("true", ignoreCase = true) }
    .orElse(false)

val releaseKeystorePath = providers.environmentVariable("GAMEHUB_RELEASE_KEYSTORE_PATH").orNull
val releaseStorePassword = providers.environmentVariable("GAMEHUB_RELEASE_STORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("GAMEHUB_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("GAMEHUB_RELEASE_KEY_PASSWORD").orNull

fun quotedBuildConfig(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

plugins {
    jacoco
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("androidx.baselineprofile")
    id("io.sentry.android.gradle")
}

abstract class GenerateExactLauncherIconTask : DefaultTask() {
    @get:InputFile
    abstract val sourceFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val drawableDir = outputDirectory.get().dir("drawable-nodpi").asFile
        drawableDir.mkdirs()
        val encoded = sourceFile.get().asFile.readText().trim()
        drawableDir.resolve("gamehub_ultra_exact.webp").writeBytes(
            Base64.getDecoder().decode(encoded)
        )
    }
}

val exactLauncherIconSource = layout.projectDirectory.file("src/main/icon/gamehub_ultra_exact.webp.b64")
val exactLauncherIconResDir = layout.buildDirectory.dir("generated/exactLauncherIcon/res")

val generateExactLauncherIcon by tasks.registering(GenerateExactLauncherIconTask::class) {
    sourceFile.set(exactLauncherIconSource)
    outputDirectory.set(exactLauncherIconResDir)
}

android {
    namespace = "com.cardenaspiero255.gamehubultra"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cardenaspiero255.gamehubultra"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 3
        versionName = "0.3.0"
        buildConfigField(
            "String",
            "EPIC_AUTH_BACKEND_URL",
            quotedBuildConfig(epicAuthBackendUrl)
        )
        buildConfigField(
            "String",
            "EPIC_OAUTH_CLIENT_ID",
            quotedBuildConfig(epicOAuthClientId)
        )
        buildConfigField(
            "String",
            "EPIC_OAUTH_REDIRECT_URI",
            quotedBuildConfig(epicOAuthRedirectUri)
        )
        buildConfigField(
            "String",
            "SUPABASE_URL",
            quotedBuildConfig(supabaseUrl)
        )
        buildConfigField(
            "String",
            "SUPABASE_PUBLISHABLE_KEY",
            quotedBuildConfig(supabasePublishableKey)
        )
        buildConfigField(
            "String",
            "SENTRY_DSN",
            quotedBuildConfig(sentryDsn)
        )
        buildConfigField(
            "String",
            "SENTRY_RELEASE",
            quotedBuildConfig(sentryRelease)
        )
    }

    signingConfigs {
        if (!releaseKeystorePath.isNullOrBlank()) {
            require(!releaseStorePassword.isNullOrBlank()) {
                "GAMEHUB_RELEASE_STORE_PASSWORD is required"
            }
            require(!releaseKeyAlias.isNullOrBlank()) {
                "GAMEHUB_RELEASE_KEY_ALIAS is required"
            }
            require(!releaseKeyPassword.isNullOrBlank()) {
                "GAMEHUB_RELEASE_KEY_PASSWORD is required"
            }
            create("secureRelease") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            enableUnitTestCoverage = gameHubEnableUnitTestCoverage.get()
        }
        release {
            signingConfig = signingConfigs.findByName("secureRelease")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        getByName("main").res.srcDir(exactLauncherIconResDir)
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric downloads runtime SDK jars outside Gradle's dependency cache.
        // Use Google's Maven Central mirror to avoid per-IP Central throttling in CI.
        unitTests.all {
            it.systemProperty(
                "robolectric.dependency.repo.url",
                "https://maven-central.storage-download.googleapis.com/maven2/"
            )
            it.systemProperty("robolectric.dependency.repo.id", "googleMavenCentral")
            it.systemProperty(
                "gamehub.test.epicAuthBackendUrl",
                "https://auth.example.invalid"
            )
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(generateExactLauncherIcon)
}

sentry {
    includeProguardMapping.set(sentryMappingUploadEnabled)
    autoUploadProguardMapping.set(sentryMappingUploadEnabled)
    authToken.set(providers.environmentVariable("SENTRY_AUTH_TOKEN"))
    org.set(providers.environmentVariable("SENTRY_ORG"))
    projectName.set(providers.environmentVariable("SENTRY_PROJECT"))
    telemetry.set(false)
    includeSourceContext.set(false)
    includeDependenciesReport.set(false)

    autoInstallation {
        enabled.set(false)
    }
    tracingInstrumentation {
        enabled.set(false)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")
    // Bundled, on-device Latin OCR; user-supplied picker image only.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("io.sentry:sentry-android:8.56.0")
    baselineProfile(project(":baseline-profile"))
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.3.21")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.mockito:mockito-core:5.14.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}


val gameHubUnitTestForks = providers.environmentVariable("GAMEHUB_UNIT_TEST_FORKS")
    .map { it.toIntOrNull() ?: 1 }
    .orElse(1)

val gameHubUnitTestHeap = providers.environmentVariable("GAMEHUB_UNIT_TEST_HEAP")
    .orElse("1024m")

tasks.withType<Test>().configureEach {
    maxParallelForks = gameHubUnitTestForks.get().coerceIn(1, 8)
    forkEvery = 0L
    maxHeapSize = gameHubUnitTestHeap.get()
    jvmArgs("-XX:+UseParallelGC")
    // Keep the complete causal stack for Robolectric/Compose failures in CI logs.
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
    extensions.configure<JacocoTaskExtension> {
        isIncludeNoLocationClasses = true
        excludes = listOf("jdk.internal.*")
    }
}


val gameHubCoverageExecutionDataDir = providers
    .environmentVariable("GAMEHUB_COVERAGE_EXECUTION_DATA_DIR")
    .orElse(layout.buildDirectory.dir("coverage-shards").map { it.asFile.absolutePath })

val gameHubCoverageClassRoot = providers
    .environmentVariable("GAMEHUB_COVERAGE_CLASS_ROOT")

tasks.register<JacocoReport>("createShardedDebugUnitTestCoverageReport") {
    group = "verification"
    description = "Generates one debug JaCoCo report from distributed unit-test shard execution data."

    val externalClassRoot = gameHubCoverageClassRoot.orNull
        ?.takeIf { it.isNotBlank() }
    if (externalClassRoot == null) {
        dependsOn("assembleDebug")
    }

    val coverageClassExcludes = listOf(
        "**/R.class",
        "**/R$*.class",
        "**/BuildConfig.*",
        "**/Manifest*.*"
    )
    classDirectories.setFrom(
        if (externalClassRoot == null) {
            files(
                fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
                    exclude(coverageClassExcludes)
                },
                fileTree(
                    layout.buildDirectory.dir(
                        "intermediates/javac/debug/compileDebugJavaWithJavac/classes"
                    )
                ) {
                    exclude(coverageClassExcludes)
                }
            )
        } else {
            files(
                fileTree(file("$externalClassRoot/tmp/kotlin-classes/debug")) {
                    exclude(coverageClassExcludes)
                },
                fileTree(
                    file(
                        "$externalClassRoot/intermediates/javac/debug/" +
                            "compileDebugJavaWithJavac/classes"
                    )
                ) {
                    exclude(coverageClassExcludes)
                }
            )
        }
    )
    sourceDirectories.setFrom(files("src/main/java", "src/main/kotlin"))
    executionData.setFrom(
        fileTree(gameHubCoverageExecutionDataDir.get()) {
            include("**/*.exec", "**/*.ec")
        }
    )

    reports {
        xml.required.set(true)
        xml.outputLocation.set(
            layout.buildDirectory.file("reports/coverage/test/debug/report.xml")
        )
        html.required.set(false)
        csv.required.set(false)
    }

    doFirst {
        require(executionData.files.any { it.isFile && it.length() > 0L }) {
            "No JaCoCo execution data was found for sharded coverage."
        }
    }
}
