pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // freeturn.aar (ядро, собранное gomobile) лежит в app/libs. flatDir вместо files():
        // Android Code Studio и IDE-синхронизация требуют, чтобы AAR резолвился как обычная зависимость.
        flatDir { dirs("app/libs") }
    }
}

rootProject.name = "FreeTurn"
include(":app")
