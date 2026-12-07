import org.jetbrains.kotlin.gradle.dsl.JvmTarget
plugins { id("com.android.application") }
android {
    namespace = "trial"
    compileSdk = 36
    defaultConfig { applicationId = "io.github.antonkulaga.glucowatch.formattrial"; minSdk = 29; targetSdk = 36; versionCode = 1; versionName = "trial" }
    flavorDimensions += "format"
    productFlavors { listOf("none", "avro", "tsfile", "parquet").forEach { create(it) { dimension = "format"; applicationIdSuffix = ".$it" } } }
    buildTypes { release {
        isMinifyEnabled = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.getByName("debug")
    } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/DEPENDENCIES", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/versions/**", "META-INF/INDEX.LIST", "META-INF/*.md") }
    lint { checkReleaseBuilds = false; abortOnError = false }
    // Optional test data packed into the APK, never committed: a folder holding tracks-bin/.
    (findProperty("trialAssets") as String?)?.let { sourceSets.getByName("main").assets.directories.add(it) }
    androidResources { noCompress += "bin" }
}
kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
val hadoopJar by configurations.creating { isTransitive = false }
val stripParquet = tasks.register<Jar>("stripParquet") {
    archiveFileName.set("parquet-hadoop-1.18.2-stripped.jar"); destinationDirectory.set(layout.buildDirectory.dir("stripped"))
    from({ hadoopJar.map { zipTree(it) } }) { exclude("shaded/parquet/it/unimi/**") }
}
dependencies {
    hadoopJar("org.apache.parquet:parquet-hadoop:1.18.2")
    "avroImplementation"("org.apache.avro:avro-android:1.12.2")
    // tsfile-2.5.0.jar already holds every class of org.apache.tsfile:common, and Android refuses duplicate classes.
    "tsfileImplementation"("org.apache.tsfile:tsfile:2.5.0") { exclude(group = "org.apache.tsfile", module = "common") }
    // parquet-column and parquet-hadoop each carry a private copy of fastutil under the same package, which
    // Android refuses as duplicate classes: parquet-hadoop is repacked without its copy.
    "parquetImplementation"("blue.strategic.parquet:parquet-floor:2.5") { exclude(group = "org.apache.parquet", module = "parquet-hadoop") }
    "parquetImplementation"(files(stripParquet))
    listOf("parquet-column", "parquet-common", "parquet-encoding", "parquet-format-structures", "parquet-jackson").forEach {
        "parquetImplementation"("org.apache.parquet:$it:1.18.2") }
    "parquetImplementation"("io.airlift:aircompressor:2.0.3")
    // Parquet writes Snappy pages by default. snappy-java ships no Android library; it is asked for its pure-Java mode.
    "parquetImplementation"("org.xerial.snappy:snappy-java:1.1.10.12")
    "parquetImplementation"("org.slf4j:slf4j-api:2.0.16")
}
