import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    application
}

// Parser notices are Java resources packaged verbatim by both APK modules.
apply { from("../gradle/line-endings.gradle.kts") }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.yaml:snakeyaml:2.7")
    // The track store's segments and commit records (docs/multimodal-storage.md). The Android subset of Avro.
    implementation("org.apache.avro:avro-android:1.12.2")
    testImplementation(kotlin("test"))
}

application {
    mainClass.set("glucowatch.core.cli.MainKt")
}

tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}

tasks.test {
    useJUnitPlatform()
    // DirectAddress sets the Host header, which Android allows and the desktop JVM restricts.
    systemProperty("sun.net.http.allowRestrictedHeaders", "true")
}
