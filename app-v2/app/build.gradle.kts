plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// One product version for the app, the firmware and the release tag.
val openPinVersionFile = rootProject.file("../VERSION")
val openPinVersion = openPinVersionFile.readText().trim()
require(Regex("""\d+\.\d+\.\d+""").matches(openPinVersion)) {
    "VERSION must contain a plain X.Y.Z version, found '$openPinVersion'"
}
val openPinVersionCode = openPinVersion
    .split(".")
    .let { (major, minor, patch) ->
        major.toInt() * 10_000 + minor.toInt() * 100 + patch.toInt()
    }

android {
    namespace = "com.openpin.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.openpin.app"
        minSdk = 26
        targetSdk = 34
        versionCode = openPinVersionCode
        versionName = openPinVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        val storePath = System.getenv("OPENPIN_KEYSTORE")
        if (!storePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(storePath)
                storePassword = System.getenv("OPENPIN_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("OPENPIN_KEY_ALIAS")
                keyPassword = System.getenv("OPENPIN_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Keep the disposable test install separate from the user's archive.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview.v$openPinVersionCode"
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            val storePath = System.getenv("OPENPIN_KEYSTORE")
            if (!storePath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":ui"))
    implementation(project(":service"))
    implementation(project(":ble"))
    implementation(project(":protocol"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    androidTestImplementation(project(":archive"))
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
}
