plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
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
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
        // The SQLDelight native driver needs the system SQLite. The static framework leaves this to
        // the app (OTHER_LDFLAGS), but the test executables are linked here.
        target.binaries.configureEach { linkerOpts("-lsqlite3") }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(project(":data"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

// Simulator for iosSimulatorArm64Test; same property as :core.
val iosSimulatorDevice = providers.gradleProperty("iosSimulatorDevice").orElse("iPhone 17")

kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTargetWithSimulatorTests>().configureEach {
    testRuns.configureEach {
        deviceId = iosSimulatorDevice.get()
    }
}
