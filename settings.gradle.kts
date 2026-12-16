pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "glucowatch"
include(":core", ":app", ":watchface", ":phone", ":extras-api")
// The full build's libraries, when scripts/fetch_extra.py has put them in extra/ (D17). // full-only
if (providers.gradleProperty("full").orNull == "true" && !file("extra/updater").isDirectory) throw GradleException("-Pfull=true needs extra/: run uv run scripts/fetch_extra.py") // full-only
if (file("extra/updater").isDirectory) { include(":extra-updater"); project(":extra-updater").projectDir = file("extra/updater") } // full-only
if (file("extra/watch-updater").isDirectory) { include(":extra-watch-updater"); project(":extra-watch-updater").projectDir = file("extra/watch-updater") } // full-only
if (file("extra/samsung-sensor").isDirectory) { include(":extra-samsung-sensor"); project(":extra-samsung-sensor").projectDir = file("extra/samsung-sensor") } // full-only
if (file("extra/garmin").isDirectory) { include(":extra-garmin"); project(":extra-garmin").projectDir = file("extra/garmin") } // full-only
