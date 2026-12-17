plugins { kotlin("jvm") version "2.1.0" }
repositories { mavenCentral() }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
// Uses the app's own source files directly, so what is checked is exactly what ships.
sourceSets["main"].kotlin.srcDir("../app/src/main/java/dev/localnotes/core")
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.json:json:20240303")
    implementation("com.anthropic:anthropic-java:3.24.0")
    testImplementation(kotlin("test"))
}
tasks.test { useJUnitPlatform(); testLogging { events("passed", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
