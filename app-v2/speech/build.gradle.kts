plugins { id("org.jetbrains.kotlin.jvm") }

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":protocol"))
    // The Android consumer supplies the matching AAR with ARM native libraries.
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.23.2")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.23.2")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    testLogging { events("passed", "skipped", "failed") }
    inputs.property("speechFixture", System.getenv("OPENPIN_SPEECH_FIXTURE") ?: "")
}
