plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.sqldelight)
}

kotlin {
    android {
        namespace = "ws.karmanov.mycashback.data"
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

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.sqldelight.coroutines.extensions)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.sqldelight.android.driver)
        }
        iosMain.dependencies {
            implementation(libs.sqldelight.native.driver)
        }
        getByName("androidHostTest").dependencies {
            // Host-only: the common tests run on JDBC SQLite; the wiring test runs the real
            // Android factory under Robolectric. Neither is packaged into the APK.
            implementation(libs.sqldelight.sqlite.driver)
            implementation(libs.robolectric)
        }
    }
}

sqldelight {
    databases {
        create("CashbackDatabase") {
            packageName.set("ws.karmanov.mycashback.data.db")
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/databases"))
            verifyMigrations.set(true)
        }
    }
}

// The acceptance command (allTests) and check both verify the committed schema and migrations.
tasks.named("check") { dependsOn("verifySqlDelightMigration") }
tasks.matching { it.name == "allTests" }.configureEach { dependsOn("verifySqlDelightMigration") }

// Simulator for iosSimulatorArm64Test; same property as :core.
val iosSimulatorDevice = providers.gradleProperty("iosSimulatorDevice").orElse("iPhone 17")

kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTargetWithSimulatorTests>().configureEach {
    testRuns.configureEach {
        deviceId = iosSimulatorDevice.get()
    }
}
