import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.21"
    kotlin("plugin.compose") version "2.2.21"
    kotlin("plugin.serialization") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

kotlin {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
        vendor.set(JvmVendorSpec.ADOPTIUM)
    }
}

// Rules shared with the Android app: compiled from its sources, so both apps always behave the same.
val syncShared by tasks.registering(Sync::class) {
    from("../app/src/main/java") {
        include(
            "app/photocompressor/engine/codec/**",
            "app/photocompressor/engine/video/VideoPlanner.kt",
            "app/photocompressor/model/**",
            "app/photocompressor/jobs/JobPace.kt",
            "app/photocompressor/ui/theme/Color.kt",
            "app/photocompressor/ui/theme/Type.kt",
        )
    }
    into(layout.buildDirectory.dir("shared"))
}
kotlin.sourceSets.main { kotlin.srcDir(syncShared) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test-junit"))
}

compose.desktop {
    application {
        javaHome = javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath.asFile.path
        mainClass = "app.photocompressor.desktop.MainKt"
        jvmArgs += listOf("-Xmx3g", "-Dapple.awt.application.appearance=system")
        nativeDistributions {
            modules("java.instrument", "jdk.unsupported", "jdk.accessibility")
            targetFormats(TargetFormat.Dmg, TargetFormat.Exe)
            packageName = "Photo Compressor"
            packageVersion = "1.0.0"
            vendor = "Abhinav Singh"
            copyright = "Designed and developed by Abhinav Singh, imabhinav.dev"
            description = "Make photos and videos smaller on your own computer"
            appResourcesRootDir.set(layout.projectDirectory.dir("resources"))
            macOS {
                bundleID = "dev.imabhinav.photocompressor.desktop"
                minimumSystemVersion = "12.0"
                iconFile.set(layout.projectDirectory.file("icons/icon.icns"))
            }
            windows {
                iconFile.set(layout.projectDirectory.file("icons/icon.ico"))
                // For the current user, so no administrator is needed.
                perUserInstall = true
                menu = true
                shortcut = true
                // Never change this: Windows uses it to update an installed copy.
                upgradeUuid = "6E1D7C0B-6C0A-4D5B-9C56-2B7E7E0F8A41"
            }
        }
    }
}

// Packaging copies the bundled programs without their permission to run.
tasks.matching { it.name == "createDistributable" || it.name == "createReleaseDistributable" }.configureEach {
    doLast {
        val programs = outputs.files.asFileTree.filter { it.parentFile.name == "resources" && it.nameWithoutExtension in setOf("ffmpeg", "ffprobe") }.files
        check(programs.size == 2) { "ffmpeg is missing. Run scripts/build-ffmpeg.sh first." }
        programs.forEach { check(it.setExecutable(true, false)) { "Can't make ${it.name} runnable" } }
    }
}

val system = when {
    System.getProperty("os.name").startsWith("Windows") -> "windows-x64"
    System.getProperty("os.arch") == "aarch64" -> "macos-arm64"
    else -> "macos-x64"
}

tasks.test {
    systemProperty("compose.application.resources.dir", layout.projectDirectory.dir("resources/$system").asFile.path)
    maxHeapSize = "2g"
}
