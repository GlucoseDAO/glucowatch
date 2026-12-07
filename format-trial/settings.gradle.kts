// A trial, never part of a release: compares binary track file formats on the JVM (docs/multimodal-storage.md).
pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("jvm") version "2.2.21" }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { mavenCentral() }
}
rootProject.name = "glucowatch-format-trial"
