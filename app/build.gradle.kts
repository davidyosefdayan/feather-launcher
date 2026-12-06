import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// The release key stays private (setup/keystore.properties, not in git). Without it, release
// builds are signed with the debug key so anyone can still build and install the app.
val releaseKey = rootProject.file("setup/keystore.properties").takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use(::load) }
}

// Android only updates an app to a build with an equal or higher versionCode, so it's the number
// of commits, which only goes up on main. Betas (-Pbeta, built by GitHub for every merge to main)
// are called "1.5 beta 112": the updater reads the part before the space.
val commits = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim().toIntOrNull() ?: 1
val beta = providers.gradleProperty("beta").isPresent

// For trying the whole update on an emulator without GitHub: -PupdateFeed=http://10.0.2.2:8000
// reads releases from that address (see the README), and -PtestVersion=1.7.1 -PtestCode=150 make a
// build that's older or newer than another. Never used for a build that's shared.
val updateFeed = providers.gradleProperty("updateFeed").orNull.orEmpty()
// The daily check asks featherlauncher.com/api/releases, which counts it. -Psite=http://10.0.2.2:8787
// asks the website running on this computer instead (npm run preview in website/).
val site = providers.gradleProperty("site").orNull ?: "https://featherlauncher.com"
val testVersion = providers.gradleProperty("testVersion").orNull
val testCode = providers.gradleProperty("testCode").orNull?.toIntOrNull()

android {
    namespace = "app.featherlauncher"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.featherlauncher"
        minSdk = 30
        targetSdk = 37
        // Raise for every release; the updater compares it with the release's tag (v1.1).
        val release = "1.8"
        versionCode = testCode ?: commits
        versionName = testVersion ?: if (beta) "$release beta $commits" else release
        buildConfigField("String", "UPDATE_FEED", "\"$updateFeed\"")
        buildConfigField("String", "SITE", "\"$site\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // A test feed on this computer is plain http, which only that build allows.
    if (updateFeed.isNotEmpty() || site.startsWith("http:")) sourceSets.getByName("release").res.srcDir("src/updateFeed/res")

    signingConfigs {
        // Feather Dev's key is public on purpose, so anyone's Dev build updates anyone else's.
        // It only ever signs app.featherlauncher.dev, which can't replace the real Feather.
        create("dev") {
            storeFile = file("feather-dev.jks")
            storePassword = "featherdev"
            keyAlias = "dev"
            keyPassword = "featherdev"
        }
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("keyPassword")
        }
    }

    buildTypes {
        // Feather Dev (./gradlew installDebug): installs next to the real Feather, with its own
        // settings, for trying out work that isn't released yet.
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = " dev"
            signingConfig = signingConfigs.getByName("dev")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (releaseKey != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The keyboard's word lists are read in place from the app's file, which needs them uncompressed.
    androidResources {
        noCompress += listOf("dict", "ngrams")
    }

    // Tests run on the computer (./gradlew test). Robolectric gives them Android's own classes,
    // like the Hebrew calendar, without a phone; only the tests use it, never the app.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // A failing test prints why, so it can be read in GitHub's log.
        unitTests.all {
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
}

dependencies {
    implementation(project(":keyboard"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}

// Every Dev build has the same versionCode, so any one installs over any other, older or newer.
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.outputs.forEach { it.versionCode.set(1) }
    }
}
