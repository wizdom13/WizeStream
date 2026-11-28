/* SPDX-License-Identifier: GPL-3.0-or-later */
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    versionCatalogs {
        create("hostLibs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "plugin-test-fixtures"
include("legacy-api", "legacy", "native")
