plugins {
    id("org.jetbrains.kotlin.jvm") version "1.9.24"
}

repositories {
    mavenCentral()
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // the app's protocol module, exactly as the Android app consumes it
    implementation(files("../../app-v2/protocol/build/libs/protocol.jar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
}

tasks.withType<JavaExec>().configureEach {
    standardInput = System.`in`
}
