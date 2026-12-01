/* SPDX-License-Identifier: GPL-3.0-or-later */
pluginManagement {
    repositories {
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("hostLibs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "plugin-test-fixtures"
include("legacy-api", "legacy", "native")
