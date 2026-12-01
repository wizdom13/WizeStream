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

rootProject.name = "wizestream-example"
