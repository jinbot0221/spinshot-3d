// Google Maven: AndroidX/Compose/CameraX. Maven Central: Kotlin, OkHttp.
pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "LASTORE_SpinShot3D"
include(":app")
