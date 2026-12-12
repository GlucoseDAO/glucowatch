// Used only when Gradle is started inside phone/, which is what F-Droid does
// with subdir: phone. The repository-root settings file is used otherwise.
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

rootProject.name = "glucowatch-phone"
include(":core")
project(":core").projectDir = file("../core")
include(":extras-api")
project(":extras-api").projectDir = file("../extras-api")
// The full build's libraries, when scripts/fetch_extra.py has put them in extra/ (D17). // full-only
if (providers.gradleProperty("full").orNull == "true" && !file("../extra/updater").isDirectory) throw GradleException("-Pfull=true needs extra/: run uv run scripts/fetch_extra.py") // full-only
if (file("../extra/updater").isDirectory) { include(":extra-updater"); project(":extra-updater").projectDir = file("../extra/updater") } // full-only
if (file("../extra/garmin").isDirectory) { include(":extra-garmin"); project(":extra-garmin").projectDir = file("../extra/garmin") } // full-only
