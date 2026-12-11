import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTargetWithSimulatorTests

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    // Test-only: parses fixture JSON in commonTest. Production code is not annotated.
    alias(libs.plugins.kotlinSerialization)
}

// Embeds every fixture JSON under core/fixtures into a generated commonTest source; see
// buildSrc/src/main/kotlin/GenerateTestFixtures.kt.
val generateTestFixtures = tasks.register<GenerateTestFixtures>("generateTestFixtures") {
    val root = layout.projectDirectory.dir("fixtures")
    fixturesRoot.set(root)
    fixtures.from(fileTree(root) { include("**/*.json") })
    fixturesRootLabel.set("core/fixtures")
    packageName.set("ws.karmanov.mycashback.core.parser.fixtures")
    outputDir.set(layout.buildDirectory.dir("generated/testFixtures/commonTest/kotlin"))
}

// Bytecode level of the jvm target. Gradle itself may run on any JDK 17..25.
val jvmBytecodeVersion = 17

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(jvmBytecodeVersion.toString()))
        }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            // LocalDate and YearMonth with exact calendar arithmetic; reused by the storage stage.
            api(libs.kotlinx.datetime)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest {
            kotlin.srcDir(generateTestFixtures.map { it.outputDir })
        }
    }
}

java {
    sourceCompatibility = JavaVersion.toVersion(jvmBytecodeVersion)
    targetCompatibility = JavaVersion.toVersion(jvmBytecodeVersion)
}

// KGP does not publish org.gradle.jvm.version on the jvm variants. Declare it explicitly so
// consumers (the Android app in particular) see 17, not the JDK that happens to run Gradle.
listOf("jvmApiElements", "jvmRuntimeElements").forEach { name ->
    configurations.named(name) {
        attributes.attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, jvmBytecodeVersion)
    }
}

// Simulator for iosSimulatorArm64Test; override with -PiosSimulatorDevice="<device name>".
val iosSimulatorDevice = providers.gradleProperty("iosSimulatorDevice").orElse("iPhone 17")

kotlin.targets.withType<KotlinNativeTargetWithSimulatorTests>().configureEach {
    testRuns.configureEach {
        deviceId = iosSimulatorDevice.get()
    }
}
