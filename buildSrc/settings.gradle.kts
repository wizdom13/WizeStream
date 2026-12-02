/*
 * SPDX-FileCopyrightText: 2025 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
pluginManagement {
    repositories {
        // Resolve Kotlin DSL directly while keeping Kotlin libraries on Maven Central.
        gradlePluginPortal {
            content {
                includeGroup("org.gradle.kotlin.kotlin-dsl")
                includeGroup("org.gradle.kotlin")
            }
        }
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        }
        mavenCentral()
    }
}

rootProject.name = "buildSrc"
