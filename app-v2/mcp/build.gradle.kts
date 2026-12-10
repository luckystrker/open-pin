plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Keep the MCP server's advertised version on the same single source as the
// Android app and the firmware. The value is generated into Kotlin because
// this module has no Android BuildConfig.
val openPinVersionFile = rootProject.file("../VERSION")
val generatedVersionDir = layout.buildDirectory.dir("generated/sources/openPinVersion/kotlin")
val generateOpenPinVersion = tasks.register("generateOpenPinVersion") {
    inputs.file(openPinVersionFile)
    outputs.dir(generatedVersionDir)
    doLast {
        val version = openPinVersionFile.readText().trim()
        val file = generatedVersionDir.get().file("com/openpin/mcp/OpenPinVersion.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package com.openpin.mcp

            // Generated from the repository VERSION file. Do not edit.
            internal const val OPEN_PIN_VERSION = "$version"
            """.trimIndent() + "\n",
        )
    }
}

kotlin {
    jvmToolchain(17)
    sourceSets["main"].kotlin.srcDir(generatedVersionDir)
}

tasks.named("compileKotlin") {
    dependsOn(generateOpenPinVersion)
}
tasks.named("compileTestKotlin") {
    dependsOn(generateOpenPinVersion)
}

dependencies {
    api(project(":protocol"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "skipped", "failed")
    }
}
