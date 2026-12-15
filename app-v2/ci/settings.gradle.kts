// CI helper: a settings file that includes the JVM protocol and speech modules.
//
//   ./gradlew -c ci/settings.gradle.kts :protocol:test :speech:test
//
// The root project of this build is `app-v2/ci`, so the Android modules are
// never configured and the job needs a JDK and nothing else - no Android SDK
// and no Android Gradle Plugin on the runner.
pluginManagement {
    repositories {
        // Avoid shared runner IP rate limits on Maven Central.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        // the version the root build declares for the app modules
        id("org.jetbrains.kotlin.jvm") version "1.9.24"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // Avoid shared runner IP rate limits on Maven Central.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven("https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

rootProject.name = "open-pin-app-v2-protocol"

include(":protocol")
project(":protocol").projectDir = file("../protocol")

include(":speech")
project(":speech").projectDir = file("../speech")
