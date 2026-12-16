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
        // Agent Tools SDK, built from github.com/aman-dhakar-191/AgentBridge
        maven("https://jitpack.io") {
            content { includeGroupByRegex("com\\.github\\.aman-dhakar-191.*") }
        }
    }
}
rootProject.name = "contacts"
include(":app")
