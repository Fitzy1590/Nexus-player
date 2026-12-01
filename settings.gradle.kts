pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google-hosted Maven Central mirror: avoids repo.maven.apache.org HTTP 429 for Robolectric artifacts.
        maven {
            url = uri("https://maven-central.storage-download.googleapis.com/maven2")
            content { includeGroup("org.robolectric") }
        }
        mavenCentral()
    }
}
rootProject.name = "NexusPlayer"
include(":app")
