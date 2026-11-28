/* SPDX-License-Identifier: GPL-3.0-or-later */
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.io.File
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.Properties
import java.util.zip.ZipFile
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    base
    kotlin("jvm") version "2.3.21" apply false
}

repositories { google() }

// Use the host's supported Kotlin/D8 combination, rather than the older compiler
// shipped in SDK build-tools. Keep this isolated from Gradle's plugin classpath.
val fixtureCompiler by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    fixtureCompiler("com.android.tools.build:builder:${hostLibs.versions.agp.get()}")
}

// This standalone project supplies only generated androidTest assets. It is never an app
// dependency and its compile-only SDK/classes must never enter either plugin archive.
val template = Properties().apply {
    file("../plugin-template/gradle.properties").inputStream().use(::load)
}
val hostSdk = file(providers.gradleProperty("pluginSdkJar").orElse("../app/build/outputs/plugin-sdk/wizestream-plugin-api.jar").get())
val androidSdk = Properties().apply {
    file("../local.properties").takeIf(File::isFile)?.inputStream()?.use(::load)
}.getProperty("sdk.dir") ?: providers.environmentVariable("ANDROID_HOME").orNull
    ?: providers.environmentVariable("ANDROID_SDK_ROOT").orNull
val generatedAssets = file(providers.gradleProperty("fixtureOutput").orElse("../app/build/generated/plugin-test-assets").get())
val legacyInterfaces = listOf(
    "org/schabi/newpipe/extractor/InfoItemExtractor.class",
    "org/schabi/newpipe/extractor/stream/StreamInfoItemExtractor.class",
    "org/schabi/newpipe/extractor/channel/ChannelInfoItemExtractor.class",
    "org/schabi/newpipe/extractor/playlist/PlaylistInfoItemExtractor.class"
)

val verifyHostSdk by tasks.registering {
    doLast {
        require(hostSdk.isFile) { "Run ./gradlew :app:pluginSdkJar first, or provide -PpluginSdkJar=/absolute/path/to/sdk.jar" }
    }
}

subprojects {
    repositories {
        google()
        if (System.getenv("GITHUB_ACTIONS") == "true") maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        maven("https://jitpack.io")
    }
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

project(":legacy-api") {
    apply(plugin = "java-library")
    extensions.configure<JavaPluginExtension> { toolchain.languageVersion.set(JavaLanguageVersion.of(21)) }
    dependencies {
        add("compileOnly", files(hostSdk))
        add("compileOnly", "com.github.spotbugs:spotbugs-annotations:${template.getProperty("spotbugsVersion")}")
    }
    tasks.named("compileJava") { dependsOn(verifyHostSdk) }
}

// Replace these four interfaces, rather than putting duplicate class definitions on a
// classpath and relying on compiler-specific first-match behavior. All other SDK types are
// host-provided. The pinned API contracts are deliberately independent of future host changes.
val legacyApiClasses = project(":legacy-api").extensions.getByType<SourceSetContainer>().named("main").map { it.output }
val legacySdkJar by tasks.registering(Jar::class) {
    dependsOn(verifyHostSdk, ":legacy-api:classes")
    archiveFileName.set("legacy-plugin-api.jar")
    destinationDirectory.set(layout.buildDirectory.dir("sdk"))
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from({ zipTree(hostSdk) }) {
        exclude(legacyInterfaces)
        exclude("META-INF/**")
    }
    from(legacyApiClasses)
    duplicatesStrategy = DuplicatesStrategy.FAIL
}

val packages = listOf("legacy", "native").associateWith { flavor ->
    project(":$flavor").run {
        apply(plugin = "java-library")
        apply(plugin = "org.jetbrains.kotlin.jvm")
        extensions.configure<KotlinJvmProjectExtension> {
            jvmToolchain(21)
            sourceSets.named("main") { kotlin.srcDir(rootProject.file("shared/src/main/kotlin")) }
        }
        val sdk = if (flavor == "legacy") files(legacySdkJar.flatMap { it.archiveFile }) else files(hostSdk)
        val desugarConfiguration = configurations.create("fixtureDesugarConfiguration")
        dependencies {
            add("compileOnly", sdk)
            add("compileOnly", "org.jetbrains.kotlin:kotlin-stdlib:2.3.21")
            add("compileOnly", "com.github.TeamNewPipe:nanojson:${template.getProperty("nanojsonVersion")}")
            add("compileOnly", "org.jsoup:jsoup:${template.getProperty("jsoupVersion")}")
            add("compileOnly", "com.github.spotbugs:spotbugs-annotations:${template.getProperty("spotbugsVersion")}")
            val artifact = if (flavor == "native") "desugar_jdk_libs_configuration_nio" else "desugar_jdk_libs_configuration"
            add(desugarConfiguration.name, "com.android.tools:$artifact:${template.getProperty("desugarJdkLibsVersion")}")
        }
        tasks.named("compileKotlin") { dependsOn(verifyHostSdk) }
        tasks.named<ProcessResources>("processResources") {
            from(rootProject.file("../plugin-template/src/main/resources/icon.png"))
        }
        val extractConfiguration = tasks.register<Copy>("extractDesugarConfiguration") {
            from({ zipTree(desugarConfiguration.singleFile) }) {
                include("META-INF/desugar/d8/desugar.json")
                eachFile { path = name }
            }
            includeEmptyDirs = false
            into(layout.buildDirectory.dir("desugar"))
        }
        val jar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
        val dexDirectory = layout.buildDirectory.dir("dex")
        val minimumApi = if (flavor == "native") 23 else 24
        val compileClasspath = configurations.named("compileClasspath")
        val dex = tasks.register<JavaExec>("dex") {
            dependsOn(tasks.named("jar"), extractConfiguration)
            classpath(fixtureCompiler)
            mainClass.set("com.android.tools.r8.D8")
            inputs.file(jar)
            inputs.files(compileClasspath)
            inputs.files(fixtureCompiler)
            inputs.property("minimumApi", minimumApi)
            inputs.file(layout.buildDirectory.file("desugar/desugar.json"))
            outputs.dir(dexDirectory)
            doFirst {
                val sdkRoot = requireNotNull(androidSdk) { "Set ANDROID_HOME, ANDROID_SDK_ROOT, or sdk.dir in the host local.properties" }
                val androidJar = File(sdkRoot, "platforms/${template.getProperty("androidPlatform")}/android.jar")
                require(androidJar.isFile) { "Install the Android platform used by plugin-template" }
                project.delete(dexDirectory)
                dexDirectory.get().asFile.mkdirs()
                val command = mutableListOf(
                    "--release", "--min-api", minimumApi.toString(),
                    "--lib", androidJar.absolutePath,
                    "--desugared-lib", layout.buildDirectory.file("desugar/desugar.json").get().asFile.absolutePath,
                    "--output", dexDirectory.get().asFile.absolutePath
                )
                compileClasspath.get().files.sortedBy(File::getAbsolutePath).forEach { command += listOf("--classpath", it.absolutePath) }
                command += jar.get().asFile.absolutePath
                args(command)
            }
        }
        tasks.register<Zip>("fixturePackage") {
            dependsOn(dex)
            archiveFileName.set("$flavor-fixture.ppp")
            destinationDirectory.set(layout.buildDirectory.dir("package"))
            from({ zipTree(jar.get().asFile) }) { exclude("META-INF/MANIFEST.MF") }
            from(dexDirectory) { include("classes*.dex") }
            doLast {
                ZipFile(archiveFile.get().asFile).use { archive ->
                    check(archive.getEntry("classes.dex") != null && archive.getEntry("plugin.json") != null && archive.getEntry("icon.png") != null)
                    val forbidden = listOf("org/schabi/", "kotlin/", "com/grack/", "org/jsoup/", "org/apache/", "j$/")
                    check(archive.entries().asSequence().none { entry -> forbidden.any(entry.name::startsWith) }) {
                        "A fixture must not bundle pinned API, host, or shared runtime classes"
                    }
                }
            }
        }
    }
}

tasks.register("prepareFixtures") {
    group = "verification"
    description = "Build and sign generic API23/native and API24/legacy Android test assets"
    dependsOn(packages.values)
    doNotTrackState("Each preparation uses an ephemeral test publisher key; no private key is persisted")
    doLast {
        val applicationAssets = rootProject.file("../app/src/main/assets").canonicalFile.toPath()
        require(!generatedAssets.canonicalFile.toPath().startsWith(applicationAssets)) { "Fixtures must never be application assets" }
        generatedAssets.mkdirs()
        val keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val publicKey = Base64.getEncoder().encodeToString(keyPair.public.encoded.takeLast(32).toByteArray())
        packages.forEach { (flavor, task) ->
            val source = task.get().archiveFile.get().asFile
            val destination = generatedAssets.resolve("$flavor-fixture.ppp")
            source.copyTo(destination, overwrite = true)
            val digest = MessageDigest.getInstance("SHA-256").digest(destination.readBytes())
            val signature = Signature.getInstance("Ed25519").run {
                initSign(keyPair.private)
                update(digest)
                sign()
            }
            check(
                Signature.getInstance("Ed25519").run {
                    initVerify(keyPair.public)
                    update(digest)
                    verify(signature)
                }
            )
            @Suppress("UNCHECKED_CAST")
            val manifest = JsonSlurper().parse(project(":$flavor").file("src/main/resources/plugin.json")) as Map<String, Any?>
            val entry = linkedMapOf<String, Any?>()
            listOf("pluginId", "name", "versionCode", "versionName", "host", "apiVersion", "author", "description", "minHostVersionCode", "minAndroidSdk", "requiredCapabilities").forEach {
                if (manifest.containsKey(it)) entry[it] = manifest[it]
            }
            entry["package"] = destination.name
            entry["sha256"] = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
            entry["signature"] = Base64.getEncoder().encodeToString(signature)
            entry["publicKey"] = publicKey
            entry["nsfw"] = false
            val catalog = mapOf("formatVersion" to 1, "name" to "Generic compatibility fixtures", "plugins" to listOf(entry))
            val index = if (flavor == "legacy") "legacy-index.json" else "native-fixture-index.json"
            generatedAssets.resolve(index).writeText(JsonOutput.prettyPrint(JsonOutput.toJson(catalog)) + "\n")
        }
        logger.lifecycle("Prepared signed generic test fixtures in $generatedAssets")
    }
}
