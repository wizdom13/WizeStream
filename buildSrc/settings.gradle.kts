/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
pluginManagement {
    repositories {
        // buildSrc resolves plugins independently of the main build.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "buildSrc"
