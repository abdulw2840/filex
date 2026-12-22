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
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        // JitPack only for the libraries published there (Termux, TDLib, libsu, junrar).
        maven {
            url = uri("https://jitpack.io")
            content { includeGroupByRegex("com\\.github\\.(termux|tdlibx|topjohnwu|junrar|WirelessAlien).*") }
        }
    }
}

rootProject.name = "filex"
include(":app")
