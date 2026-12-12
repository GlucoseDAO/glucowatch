import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The seams of the full build (D17): what the full build implements and the phone app looks up. Free code, built
// in both builds; the F-Droid build simply has no implementation. Keep it small and stable: the full build's libraries
// depend on it, never on the app.
plugins {
    id("com.android.library")
}

android {
    namespace = "io.github.antonkulaga.glucowatch.extras"
    compileSdk = 36
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // LinkFile and the link's limits: the files a full build moves between phone and watch.
    api(project(":core"))
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
