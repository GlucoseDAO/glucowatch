import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

// LF for everything packaged byte for byte, so the APK matches F-Droid's build on any OS.
apply { from("../gradle/line-endings.gradle.kts") }

// Developer defaults from <project>/.env (see .env.example), same rules as core's DotEnv.
// Compiled into DEBUG builds only; release builds always get empty strings.
val dotEnv: Map<String, String> = rootProject.file(".env").takeIf { it.isFile }?.readLines().orEmpty().mapNotNull { raw ->
    val line = raw.trim().removePrefix("export ").trim()
    if (line.isEmpty() || line.startsWith("#") || '=' !in line) return@mapNotNull null
    val value = line.substringAfter('=').trim()
    line.substringBefore('=').trim() to
        if (value.length >= 2 && value.first() == value.last() && value.first() in "\"'") value.substring(1, value.length - 1)
        else value.replace(Regex("""\s+#.*$"""), "")
}.toMap()

val devDefaults = listOf(
    "DEXCOM_USERNAME", "DEXCOM_PASSWORD", "DEXCOM_REGION",
    "NIGHTSCOUT_URL", "NIGHTSCOUT_TOKEN", "NIGHTSCOUT_API",
    "GLUCOWATCH_SOURCE", "GLUCOWATCH_ALSO", "GLUCOWATCH_UNIT", "GLUCOWATCH_PREDICTION",
    "CARELINK_COUNTRY", "CARELINK_USERNAME", "CARELINK_PASSWORD",
).associateWith { key ->
    val value = (System.getenv(key) ?: dotEnv[key] ?: "").trim()
    if (key == "CARELINK_COUNTRY") value.uppercase() else value
}
val carelinkCountry = devDefaults.getValue("CARELINK_COUNTRY")
require(carelinkCountry.isEmpty() || carelinkCountry.matches(Regex("[A-Z]{2}"))) {
    ".env: CARELINK_COUNTRY must be two letters, such as DE"
}

fun checkDefault(key: String, allowed: Set<String>) = devDefaults.getValue(key).lowercase().let {
    require(it.isEmpty() || it in allowed) { ".env: $key must be one of $allowed, got '$it'" }
}
checkDefault("DEXCOM_REGION", setOf("eu", "ous", "us", "jp"))
checkDefault("NIGHTSCOUT_API", setOf("v1", "v3"))
checkDefault("GLUCOWATCH_SOURCE", setOf("demo", "share", "nightscout", "carelink", "phone"))
devDefaults.getValue("GLUCOWATCH_ALSO").lowercase().split(',').map(String::trim).filter(String::isNotEmpty).forEach {
    require(it in setOf("nightscout", "carelink")) { ".env: GLUCOWATCH_ALSO lists nightscout and carelink, got '$it'" }
}
checkDefault("GLUCOWATCH_UNIT", setOf("mmol", "mmol/l", "mgdl", "mg/dl"))
checkDefault("GLUCOWATCH_PREDICTION", setOf("true", "false"))

fun javaString(value: String) = "\"" + value
    .replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n") + "\""

android {
    // assembleRelease skips lint's release check (lintVitalAnalyzeRelease) in this module only. On 2026-12-10 it
    // failed 3 times in 5 fresh builds with "zip END header not found" (a jar read half-written) while analysing
    // ChartRenderer.kt, and passed 5 times in 5 the next hour; the failing jar was not found. F-Droid builds once,
    // so one bad roll fails a release. The check never changes the APK. Run it by hand with `../gradlew lintRelease`.
    lint { checkReleaseBuilds = false }
    sourceSets.getByName("main").kotlin.directories.add(file("../android-shared").absolutePath)
    namespace = "io.github.antonkulaga.glucowatch"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.antonkulaga.glucowatch"
        minSdk = 33
        targetSdk = 36
        versionCode = 50
        versionName = "0.1.46-trial.1"
    }

    buildFeatures {
        buildConfig = true
    }
    sourceSets.getByName("debug").kotlin.directories.add(file("../onnx-inference").absolutePath)

    buildTypes {
        getByName("debug") {
            devDefaults.forEach { (key, value) -> buildConfigField("String", "DEV_$key", javaString(value)) }
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            devDefaults.keys.forEach { key -> buildConfigField("String", "DEV_$key", "\"\"") }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "META-INF/*.kotlin_module"
        // core/'s track store, which the watch does not call: Avro and TsFile each carry a list of their build's
        // dependencies under this name, and TsFile its error texts (160 KB).
        resources.excludes += setOf("META-INF/DEPENDENCIES", "org/apache/tsfile/i18n/*.properties")
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    debugImplementation("com.microsoft.onnxruntime:onnxruntime-android:1.28.0")
    implementation(project(":core"))
    // The full build's seams (D17); free code, with no implementation in the F-Droid build.
    implementation(project(":extras-api"))
    if (findProject(":extra-watch-updater") != null) implementation(project(":extra-watch-updater")) // full-only
    if (findProject(":extra-samsung-sensor") != null) implementation(project(":extra-samsung-sensor")) // full-only
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1")
    implementation("androidx.wear.tiles:tiles:1.6.2")
    implementation("androidx.wear.protolayout:protolayout:1.4.2")
    implementation("androidx.concurrent:concurrent-futures:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
