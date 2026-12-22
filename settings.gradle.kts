pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "IPTVPlayerPhone"
// Plain Kotlin code shared by the Android and Windows apps.
include(":core")
// -PaureaWindows builds the Windows app only (no Android SDK needed). Without it, the
// Android apps build as before and never see the desktop module or its plugins.
if (providers.gradleProperty("aureaWindows").isPresent) {
    include(":desktop")
    // VideoLAN publishes VLC for Windows here. Nothing else comes from it, and the Android builds don't know it.
    dependencyResolutionManagement { repositories { exclusiveContent {
        forRepository {
            ivy("https://api.nuget.org/v3-flatcontainer") {
                patternLayout { artifact("[module]/[revision]/[module].[revision].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeGroup("nuget") }
    } } }
} else {
    include(":app")
    include(":tv")
}
