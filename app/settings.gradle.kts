// Used only when Gradle is started inside app/, which is what F-Droid does
// with subdir: app. The repository-root settings file is used otherwise.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "9.0.1"
        id("com.android.library") version "9.0.1"
        kotlin("jvm") version "2.2.21"
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "glucowatch-app"
include(":core")
project(":core").projectDir = file("../core")
include(":extras-api")
project(":extras-api").projectDir = file("../extras-api")
// The full build's libraries, when scripts/fetch_extra.py has put them in extra/ (D17). // full-only
if (providers.gradleProperty("full").orNull == "true" && !file("../extra/watch-updater").isDirectory) throw GradleException("-Pfull=true needs extra/: run uv run scripts/fetch_extra.py") // full-only
if (file("../extra/watch-updater").isDirectory) { include(":extra-watch-updater"); project(":extra-watch-updater").projectDir = file("../extra/watch-updater") } // full-only
// Night beats need Samsung's Health Sensor SDK, which no repository carries (D43): the module is left out without it. // full-only
val samsungSensorAar = (providers.gradleProperty("samsungSensorAar").orNull ?: System.getenv("SAMSUNG_SENSOR_AAR"))?.takeIf { it.isNotBlank() }?.let { file(it) } ?: file("../extra/samsung-sensor/libs/samsung-health-sensor-api-1.4.1.aar") // full-only
if (file("../extra/samsung-sensor").isDirectory && samsungSensorAar.isFile) { include(":extra-samsung-sensor"); project(":extra-samsung-sensor").projectDir = file("../extra/samsung-sensor"); gradle.extensions.extraProperties.set("samsungSensorAar", samsungSensorAar.absolutePath) } // full-only
if (file("../extra/samsung-sensor").isDirectory && !samsungSensorAar.isFile) logger.warn("Night beats left out of this full build: no Samsung Health Sensor SDK at -PsamsungSensorAar, SAMSUNG_SENSOR_AAR or ../extra/samsung-sensor/libs/samsung-health-sensor-api-1.4.1.aar (glucowatch-extra README)") // full-only
