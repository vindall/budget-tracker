import com.android.build.api.artifact.SingleArtifact

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "id.personal.budget"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "id.personal.budget"
        minSdk = 36 // Android 16. The app is only for one phone, so older versions need no support.
        targetSdk = 36
        versionCode = 3
        versionName = "0.3-manual"
    }

    buildTypes {
        release {
            // Same key as debug builds, so switching between the two keeps the app's data.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Pass -Pscreenshots=/some/folder to keep pictures of the screens.
        unitTests.all { test -> providers.gradleProperty("screenshots").orNull?.let { test.systemProperty("screenshots", it) } }
    }
}

// Room writes each database version here. Commit these files: migrations are checked against them.
room3 { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.room.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.serialization.json)
    ksp(libs.room.compiler)

    // Robolectric simulates Android on the computer. None of these are part of the installed app.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

/** Fails the build if the app, or any library merged into it, asks for internet access. */
abstract class CheckOfflineTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun check() {
        if ("android.permission.INTERNET" in manifest.get().asFile.readText()) {
            throw GradleException("The merged manifest requests INTERNET. This app must stay offline.")
        }
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val check = tasks.register<CheckOfflineTask>("check${name}Offline") {
            manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        }
        tasks.matching { it.name == "assemble$name" || it.name == "check" }.configureEach { dependsOn(check) }
    }
}
