pluginManagement {
    repositories {
        google()
        // Зеркало JetBrains cache-redirector: в этой среде Maven Central (repo1/repo.maven.apache.org)
        // возвращает HTTP 429. Стоит ПЕРЕД gradlePluginPortal(), т.к. Portal перенаправляет
        // артефакты Central обратно на repo.maven.apache.org. На своей машине можно вернуть mavenCentral().
        maven(url = "https://cache-redirector.jetbrains.com/maven-central")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // На своей машине можно заменить на mavenCentral().
        maven(url = "https://cache-redirector.jetbrains.com/maven-central")
        gradlePluginPortal()
    }
}

rootProject.name = "tez-keyboard"
include(":app")
include(":core")
include(":benchmark")
