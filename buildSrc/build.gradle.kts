// Build logic shared by the modules: the GenerateTestFixtures task (used by :core and :shared), and
// the OCR model lock and manifest permission checks (used by :androidApp).
plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
}

dependencies {
    // Test-only: the lock-file parser and manifest checks (./gradlew -p buildSrc test).
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
