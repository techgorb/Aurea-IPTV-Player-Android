pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "IPTVPlayerPhone"
// Plain Kotlin code shared by the Android and Windows apps.
include(":core")
// -PaureaWindows builds the Windows app only (no Android SDK needed). Without it, the
// Android apps build as before and never see the desktop module or its plugins.
if (providers.gradleProperty("aureaWindows").isPresent) {
    include(":desktop")
} else {
    include(":app")
    include(":tv")
}
