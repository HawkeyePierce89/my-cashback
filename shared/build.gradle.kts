plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    // The navigation routes are @Serializable; kotlinx-serialization-core comes with navigation.
    alias(libs.plugins.kotlinSerialization)
}

// Embeds the real OCR fixtures (core/fixtures/real) into commonTest for the end-to-end import tests:
// the engine inputs and the expected import entries as text, and the screenshots as bytes for the
// device OCR tests. The paths stay relative to core/fixtures, e.g. "real/rows-dark.vision.json".
val generateTestFixtures = tasks.register<GenerateTestFixtures>("generateTestFixtures") {
    val root = layout.settingsDirectory.dir("core/fixtures")
    fixturesRoot.set(root)
    fixtures.from(fileTree(root) { include("real/*.vision.json", "real/*.paddle.json", "real/*.import.json") })
    binaryFixtures.from(fileTree(root) { include("real/*.jpg") })
    fixturesRootLabel.set("core/fixtures")
    packageName.set("ws.karmanov.mycashback.ui.testing")
    outputDir.set(layout.buildDirectory.dir("generated/testFixtures/commonTest/kotlin"))
}

// Android lint reads the host-test sources, the generated fixtures included, without the task
// dependency the compile tasks get from the source directory, so it is declared by hand.
tasks.configureEach {
    if (name.contains("lint", ignoreCase = true) && name.contains("HostTest")) dependsOn(generateTestFixtures)
}

kotlin {
    android {
        namespace = "ws.karmanov.mycashback.shared"
        compileSdk {
            version = release(libs.versions.androidCompileSdk.get().toInt()) {
                minorApiLevel = libs.versions.androidCompileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.androidMinSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
        withHostTest {}
        // The KMP library target does not package Compose resources (strings.xml) into the Android
        // library unless Android resources are enabled; without them every stringResource fails.
        androidResources {
            enable = true
        }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
        // The SQLDelight native driver needs the system SQLite, and the screenshot import Vision and
        // PhotosUI. The static framework leaves these to the app (OTHER_LDFLAGS), but the test
        // executables are linked here.
        target.binaries.configureEach { linkerOpts("-lsqlite3", "-framework", "Vision", "-framework", "PhotosUI") }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(project(":data"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            // Material 3 components, light and dark color schemes, 48 dp minimum touch targets.
            implementation(libs.compose.material3)
            // The shared strings.xml and the generated Res accessors.
            implementation(libs.compose.components.resources)
            // Keeps each screen's state holder across configuration changes, scoped to its route.
            implementation(libs.lifecycle.viewmodel.compose)
            // LifecycleStartEffect: the foreground signal for the cleanup and the month refresh.
            implementation(libs.lifecycle.runtime.compose)
            // Back stack with type-safe routes, system and predictive back, a ViewModelStore per entry.
            implementation(libs.navigation.compose)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            // Parses the embedded real OCR fixtures for the end-to-end import tests.
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest {
            kotlin.srcDir(generateTestFixtures.map { it.outputDir })
        }
        getByName("androidHostTest").dependencies {
            // Host-only: in-memory JDBC SQLite stores for the common tests. Not packaged into the APK.
            implementation(libs.sqldelight.sqlite.driver)
        }
        iosTest.dependencies {
            // In-memory native SQLite stores for the common tests on the simulator.
            implementation(libs.sqldelight.native.driver)
            // runComposeUiTest for the Compose UI tests on the iOS simulator.
            implementation(libs.compose.ui.test)
        }
    }
}

compose.resources {
    // Res is generated in the ui package and stays internal to :shared.
    packageOfResClass = "ws.karmanov.mycashback.ui.resources"
    publicResClass = false
}

// Simulator for iosSimulatorArm64Test; same property as :core.
val iosSimulatorDevice = providers.gradleProperty("iosSimulatorDevice").orElse("iPhone 17")

kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTargetWithSimulatorTests>().configureEach {
    testRuns.configureEach {
        deviceId = iosSimulatorDevice.get()
    }
}

// Apple Vision finds no text at all, without an error, in a process started with
// `simctl spawn --standalone`, KGP's default, which runs without the booted simulator's services.
// The Vision tests (VisionImportTest) therefore run on a booted simulator: the test task boots the
// device first and shuts it down when it is done, unless it was already running.
val simulatorBootedByTests = layout.buildDirectory.file("tmp/ios-simulator-booted-by-tests").map { it.asFile }
val shutdownTestSimulator = tasks.register("shutdownTestSimulator") {
    description = "Shuts down the simulator the iOS tests booted, if they booted it."
    val marker = simulatorBootedByTests
    val device = iosSimulatorDevice
    doLast {
        val file = marker.get()
        if (file.exists()) {
            ProcessBuilder("xcrun", "simctl", "shutdown", device.get()).inheritIO().start().waitFor()
            file.delete()
        }
    }
}
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    standalone.set(false)
    val marker = simulatorBootedByTests
    val device = iosSimulatorDevice
    doFirst {
        val name = device.get()
        val state = ProcessBuilder("xcrun", "simctl", "list", "devices", "booted").start().inputStream.bufferedReader().readText()
        if (!Regex("^\\s*${Regex.escape(name)} \\(", RegexOption.MULTILINE).containsMatchIn(state)) {
            val boot = ProcessBuilder("xcrun", "simctl", "bootstatus", name, "-b").redirectErrorStream(true).start()
            val output = boot.inputStream.bufferedReader().readText()
            if (boot.waitFor() != 0) throw GradleException("Cannot boot the simulator \"$name\":\n$output")
            marker.get().apply { parentFile.mkdirs() }.writeText(name)
        }
    }
    finalizedBy(shutdownTestSimulator)
}

// All app-authored text lives in composeResources/values/strings.xml. This check fails the build when
// a main-source .kt file holds a Cyrillic character, or passes a string literal straight to Text( or
// contentDescription =.
val verifyNoHardcodedText = tasks.register("verifyNoHardcodedText") {
    group = "verification"
    description = "Fails when shared main sources hold UI text outside strings.xml."
    val sources = fileTree("src") { include("*Main/**/*.kt") }
    val root = layout.projectDirectory.asFile
    inputs.files(sources).withPropertyName("sources")
    doLast {
        val cyrillic = Regex("[\\u0400-\\u04FF]")
        val literalText = Regex("\\bText\\(\\s*(text\\s*=\\s*)?\"")
        val literalDescription = Regex("contentDescription\\s*=\\s*\"")
        val problems = sources.files.sortedBy { it.path }.flatMap { file ->
            val path = file.relativeTo(root).path
            val text = file.readText()
            file.readLines().flatMapIndexed { index, line ->
                listOfNotNull(
                    "$path:${index + 1}: Cyrillic text".takeIf { cyrillic.containsMatchIn(line) },
                )
            } + listOf(literalText to "a string literal passed to Text(", literalDescription to "a string literal for contentDescription")
                .flatMap { (regex, what) ->
                    regex.findAll(text).map { match ->
                        "$path:${text.substring(0, match.range.first).count { it == '\n' } + 1}: $what"
                    }.toList()
                }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Hardcoded UI text; move it to composeResources/values/strings.xml:\n" + problems.joinToString("\n"))
        }
    }
}

tasks.named("check") { dependsOn(verifyNoHardcodedText) }
tasks.named("allTests") { dependsOn(verifyNoHardcodedText) }
