import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        allWarningsAsErrors = true
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

val fixtures = rootDir.resolve("../contract/fixtures")
tasks.test {
    useJUnitPlatform()
    inputs.dir(fixtures)
    systemProperty("nurserylog.fixtures", fixtures.path)
    // Results from a live server are never reused.
    val testServer = System.getenv("NL_TEST_SERVER").orEmpty()
    inputs.property("testServer", testServer)
    outputs.upToDateWhen { testServer.isEmpty() }
    outputs.cacheIf { testServer.isEmpty() }
}
