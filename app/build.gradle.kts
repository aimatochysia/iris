plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The release workflow passes these. Any other build is 0.0.0.
val version = providers.gradleProperty("irisVersion").getOrElse("0.0.0")
val (major, minor, patch) = version.split('.').map(String::toInt)
val keystore = providers.environmentVariable("IRIS_KEYSTORE").orNull

android {
    namespace = "io.github.aimatochysia.iris"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.aimatochysia.iris"
        minSdk = 28 // Android 9, what the Galaxy A50s shipped with
        targetSdk = 36
        versionName = version
        versionCode = maxOf(1, major * 1_000_000 + minor * 1_000 + patch)
        buildConfigField("String", "MINISIGN_KEY", "\"${providers.gradleProperty("irisMinisignKey").getOrElse("")}\"")
        buildConfigField("String", "REPO", "\"aimatochysia/iris\"")
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("IRIS_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("IRIS_KEY_ALIAS")
            keyPassword = System.getenv("IRIS_KEYSTORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // without the release key (pull requests, your own machine) the debug key signs, so the same build can still be tried
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug { applicationIdSuffix = ".debug" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { warningsAsErrors = false; abortOnError = true }
}

kotlin { jvmToolchain(17) }

// The app itself has no dependencies. These are for tests on the build machine.
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
