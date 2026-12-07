plugins { kotlin("jvm"); application }
kotlin { jvmToolchain(21) }
dependencies {
    implementation("org.apache.avro:avro-android:1.12.2")
    implementation("org.apache.tsfile:tsfile:2.5.0")
    implementation("blue.strategic.parquet:parquet-floor:2.5")
    runtimeOnly("org.slf4j:slf4j-nop:2.0.16")
}
application { mainClass.set("trial.MainKt"); applicationDefaultJvmArgs = listOf("-Xmx4g") }
tasks.register("deps") { doLast { configurations["runtimeClasspath"].resolvedConfiguration.resolvedArtifacts
    .sortedBy { it.file.name }.forEach { println("${it.file.length()}\t${it.moduleVersion.id}") } } }
