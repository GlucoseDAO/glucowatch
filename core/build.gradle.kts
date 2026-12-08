import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    application
    // Fails the check when core/ calls anything newer than the oldest Android the apps support (API 29):
    // core/ is plain JVM code, and its JVM tests cannot see such a call (Stream.toList() reached main once).
    id("ru.vyarus.animalsniffer") version "2.0.1"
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
    signature("com.toasttab.android:gummy-bears-api-29:0.16.0@signature")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.yaml:snakeyaml:2.7")
    // The track store's segments and commit records (docs/multimodal-storage.md). The Android subset of Avro.
    implementation("org.apache.avro:avro-android:1.12.2")
    // Dense signals (raw pulse signal, an accelerometer) as TsFile segments, step 7. Its jar already holds every
    // class of org.apache.tsfile:common, which Android refuses as duplicates. The store writes GZIP, the JDK's
    // own; TsFile's other compressors come as libraries with native code inside, never loaded, so left out.
    implementation("org.apache.tsfile:tsfile:2.5.0") {
        exclude(group = "org.apache.tsfile", module = "common")
        exclude(group = "com.github.luben", module = "zstd-jni")
        exclude(group = "org.xerial.snappy", module = "snappy-java")
        exclude(group = "at.yawk.lz4", module = "lz4-java")
        exclude(group = "org.tukaani", module = "xz")
    }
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
