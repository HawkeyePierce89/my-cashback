import com.android.build.api.artifact.SingleArtifact
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

android {
    namespace = "ws.karmanov.mycashback"
    compileSdk {
        version = release(libs.versions.androidCompileSdk.get().toInt()) {
            minorApiLevel = libs.versions.androidCompileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "ws.karmanov.mycashback"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        // Instrumented tests (src/androidTest) on the API 26 emulator: tools/android/connected-api26.sh.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The phone ABIs only: ONNX Runtime ships native libraries for four, and each costs megabytes.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        debug {
            // Emulators on Intel hosts (the API 26 test AVD there uses the x86_64 image).
            ndk {
                abiFilters += "x86_64"
            }
        }
    }

    androidResources {
        // ONNX Runtime maps the models straight from the APK; stored uncompressed, they need no copy.
        noCompress += "onnx"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// The bundled OCR models must match androidApp/ocr-models.lock before anything is built. Offline:
// tools/models/fetch-paddle-models.sh is the only thing that downloads them.
val verifyOcrModels = tasks.register<VerifyOcrModels>("verifyOcrModels") {
    group = "verification"
    description = "Checks the bundled OCR models against ocr-models.lock (SHA-256 and size)."
    lockFile.set(layout.projectDirectory.file("ocr-models.lock"))
    modelsDir.set(layout.projectDirectory.dir("src/main/assets/ocr"))
    stamp.set(layout.buildDirectory.file("verifyOcrModels/verified.txt"))
}
tasks.named("preBuild") {
    dependsOn(verifyOcrModels)
}

// The app requests no permission. The check reads the merged release manifest, so a permission that
// a library contributes fails :androidApp:check too.
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        tasks.register<VerifyManifestPermissions>("verifyManifestPermissions") {
            group = "verification"
            description = "Fails when the merged release manifest requests any permission."
            mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
            stamp.set(layout.buildDirectory.file("verifyManifestPermissions/verified.txt"))
        }
    }
}
tasks.named("check") {
    dependsOn("verifyManifestPermissions")
}

// The real screenshots and their expectations for the OCR device tests (src/androidTest), copied
// from core/fixtures/real into the test APK's assets under real/. Only the kinds the tests read.
abstract class SyncOcrTestFixtures : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val fixtures: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun sync() {
        fileSystem.sync {
            from(fixtures)
            into(outputDir.dir("real"))
        }
    }
}
val syncOcrTestFixtures = tasks.register<SyncOcrTestFixtures>("syncOcrTestFixtures") {
    fixtures.from(
        rootProject.fileTree("core/fixtures/real") {
            include("*.jpg", "*.import.json", "*.paddle.json", "*.vision.json", "*.pixels.json")
        },
    )
}
androidComponents {
    onVariants { variant ->
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(syncOcrTestFixtures, SyncOcrTestFixtures::outputDir)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.onnxruntime.android)
    // The OCR engine runs on Dispatchers.Default and is cancellable (:shared keeps it implementation).
    implementation(libs.kotlinx.coroutines.core)

    // Test-only: none of these is packaged into the app.
    // JVM unit tests of the pure OCR steps (src/test): kotlin.test on JUnit 4, which AGP runs.
    testImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    // runAndroidComposeUiTest on the emulator; the debug-only manifest registers its host Activity.
    androidTestImplementation(libs.compose.ui.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    // :data keeps the driver as implementation, so AndroidSqliteDriver is otherwise not visible here;
    // the tests open in-memory stores with it.
    androidTestImplementation(libs.sqldelight.android.driver)
    androidTestImplementation(kotlin("test"))
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.kotlinx.serialization.json)
}
