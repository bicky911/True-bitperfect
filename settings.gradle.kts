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

        // usbdac's official Maven registry. The repository is only needed when
        // the valid local AARs in app/libs are absent.
        val githubActor = System.getenv("GITHUB_ACTOR")
        val githubToken = System.getenv("GITHUB_TOKEN")
        if (!githubActor.isNullOrBlank() && !githubToken.isNullOrBlank()) {
            maven {
                name = "usbdacGitHubPackages"
                url = uri("https://maven.pkg.github.com/johnneerdael/usbdac")
                credentials {
                    username = githubActor
                    password = githubToken
                }
            }
        }
    }
}

rootProject.name = "TrueBitperfect"
include(":app")
