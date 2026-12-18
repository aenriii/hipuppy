import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

abstract class CopyThemePacksTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copyPacks() {
        val src = sourceDir.get().asFile
        val dst = outputDir.get().asFile.resolve("themes")
        dst.deleteRecursively()
        dst.mkdirs()
        src.listFiles { file -> file.isFile && file.extension == "json" }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                file.copyTo(dst.resolve(file.name), overwrite = true)
            }
    }
}

val skipRustCore = providers.gradleProperty("skipRustCore").isPresent
val googleWebClientId = providers.gradleProperty("hipuppy.googleWebClientId").orElse("").get()
val discordClientId = providers.gradleProperty("hipuppy.discordClientId").orElse("").get()

val buildRustCore = tasks.register<Exec>("buildRustCore") {
    group = "build"
    description = "Builds hipuppy-core Android libraries and UniFFI Kotlin bindings"
    workingDir = rootProject.layout.projectDirectory.dir("..").asFile
    commandLine("bash", "scripts/build-android-core.sh")
    onlyIf { !skipRustCore }
}

android {
    namespace = "app.hipuppy"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.hipuppy"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "DISCORD_CLIENT_ID", "\"$discordClientId\"")
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8787/v1\"")
        }
        release {
            isMinifyEnabled = true
            buildConfigField("String", "API_BASE_URL", "\"https://api.hipuppy.app/v1\"")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    sourceSets {
        getByName("main") {
            kotlin.srcDir(layout.buildDirectory.dir("generated/hipuppy-core/kotlin"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Screenshots of real screens against a seeded dev server: see docs/dev/screenshots.md
            providers.gradleProperty("hipuppy.screenshots").orNull?.let { out ->
                it.systemProperty("hipuppy.screenshots", out)
                it.systemProperty("roborazzi.test.record", "true")
                it.systemProperty(
                    "hipuppy.demo.accounts",
                    rootProject.layout.projectDirectory.file("../.dev/demo-accounts.json").asFile.absolutePath,
                )
            }
            it.systemProperty(
                "hipuppy.themes.packs.dir",
                rootProject.layout.projectDirectory.dir("../themes/packs").asFile.absolutePath,
            )
            it.systemProperty(
                "jna.library.path",
                rootProject.layout.projectDirectory.dir("../target/debug").asFile.absolutePath,
            )
            it.systemProperty(
                "hipuppy.test.server.url",
                providers.gradleProperty("hipuppy.test.server.url")
                    .orElse("http://localhost:8787/v1")
                    .get(),
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.configureEach {
    if (name == "preBuild") {
        dependsOn(buildRustCore)
    }
}

androidComponents {
    onVariants { variant ->
        val taskName = "copy${variant.name.replaceFirstChar { it.uppercase() }}ThemePacks"
        val copyTask = tasks.register<CopyThemePacksTask>(taskName) {
            sourceDir.set(rootProject.layout.projectDirectory.dir("../themes/packs"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            taskProvider = copyTask,
            wiredWith = CopyThemePacksTask::outputDir,
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.google.identity.googleid)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.exifinterface)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.zxing.core)
    implementation(libs.jna) {
        artifact {
            type = "aar"
        }
    }

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.jna)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
