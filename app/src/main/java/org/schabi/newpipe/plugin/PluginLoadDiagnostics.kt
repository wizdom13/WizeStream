/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import java.util.Collections
import java.util.IdentityHashMap
import org.schabi.newpipe.extractor.plugin.PipePipePlugin
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi

/** A bounded startup report containing runtime metadata and code symbols, never raw error text. */
internal object PluginLoadDiagnostics {
    data class Failure(val summary: String, val report: String? = null)

    fun describe(
        plugin: PluginManager.InstalledPlugin,
        requestedApi: String?,
        error: Throwable,
        appVersion: String,
        appVersionCode: Int,
        androidSdk: Int
    ): Failure {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val causes = mutableListOf<String>()
        var next: Throwable? = error
        while (next != null && causes.size < MAX_CAUSES && seen.add(next)) {
            val cause = next
            val symbol = runCatching { linkageSymbol(cause) }.getOrNull() ?: hostReason(cause)
            causes += cause.javaClass.name.take(MAX_SYMBOL_LENGTH) + if (symbol == null) "" else ": $symbol"
            next = runCatching { cause.cause }.getOrNull()
        }
        val summary = causes.last().substringAfterLastTypePackage()
        val report = buildString {
            appendLine("WizeStream plugin startup")
            appendLine("Plugin: ${label(plugin.pluginId)}")
            appendLine("Plugin version: ${label(plugin.versionName)} (${plugin.versionCode})")
            appendLine("Plugin host: ${label(plugin.host)}")
            appendLine("Requested API: ${requestedApi?.let(::label) ?: "unavailable"}")
            appendLine("Supported APIs: ${WizeStreamPluginApi.HOST} ${WizeStreamPluginApi.API_VERSION_MAJOR}.${WizeStreamPluginApi.API_VERSION_MINOR}; ${WizeStreamPluginApi.PIPEPIPE_HOST} ${PipePipePlugin.API_VERSION_MAJOR}.${PipePipePlugin.API_VERSION_MINOR}")
            appendLine("App: ${label(appVersion)} ($appVersionCode)")
            appendLine("Android SDK: $androidSdk")
            causes.forEachIndexed { index, cause -> appendLine("${index + 1}. $cause") }
            if (next != null) appendLine("Further causes omitted (cycle or depth limit).")
        }.trimEnd()
        return Failure(summary, report)
    }

    private fun String.substringAfterLastTypePackage(): String {
        val type = substringBefore(": ").substringAfterLast('.')
        return type + if (contains(": ")) ": ${substringAfter(": ")}" else ""
    }

    private fun label(value: String): String = value.take(200).replace(UNSAFE_LABEL, "_")

    private fun hostReason(error: Throwable): String? {
        if (error !is PluginException) return null
        val message = runCatching { error.message }.getOrNull() ?: return null
        if (message in HOST_ERRORS || COMPATIBILITY_REASON.matches(message)) return message
        return if (message.startsWith("Plugin requires unsupported WizeStream capabilities:")) {
            "Plugin requires unsupported WizeStream capabilities"
        } else {
            null
        }
    }

    private fun linkageSymbol(error: Throwable): String? {
        if (error !is LinkageError && error !is ClassNotFoundException) return null
        val message = runCatching { error.message }.getOrNull() ?: return null
        // Linkage messages sometimes include a DEX path or arbitrary plugin data. Extract only
        // recognized VM symbol formats; do not copy URLs, headers, credentials or path suffixes.
        if (message.length > MAX_MESSAGE_LENGTH || SENSITIVE.containsMatchIn(message)) return null
        return when (error) {
            is NoClassDefFoundError, is ClassNotFoundException -> {
                CLASS_NAME.matchEntire(message)?.value
                    ?: ANDROID_CLASS.find(message)?.groupValues?.get(1)
                    ?: ANDROID_MISSING_CLASS.find(message)?.groupValues?.get(1)
            }

            is NoSuchMethodError -> JVM_METHOD.matchEntire(message)?.groupValues?.get(1)
                ?: ANDROID_METHOD.find(message)?.let { "${it.groupValues[2]}.${it.groupValues[1]}" }

            is NoSuchFieldError -> JVM_FIELD.matchEntire(message)?.value

            else -> null
        }?.take(MAX_SYMBOL_LENGTH)
    }

    private const val MAX_CAUSES = 8
    private const val MAX_MESSAGE_LENGTH = 4096
    private const val MAX_SYMBOL_LENGTH = 400
    private const val IDENTIFIER = "[A-Za-z_$][A-Za-z0-9_$]*"
    private const val QUALIFIED = "(?:$IDENTIFIER[./])++$IDENTIFIER"
    private val CLASS_NAME = Regex(QUALIFIED)
    private val ANDROID_CLASS = Regex("^Failed resolution of: L($QUALIFIED);")
    private val ANDROID_MISSING_CLASS = Regex("^Didn't find class \"($QUALIFIED)\"")
    private val JVM_METHOD = Regex("^'?((?:$QUALIFIED|$IDENTIFIER)(?:\\[\\])* $QUALIFIED\\([A-Za-z0-9_.$, \\[\\]]*\\))'?$")
    private val ANDROID_METHOD = Regex("^No (?:static|virtual|direct|interface) method ($IDENTIFIER\\([A-Za-z0-9_$/;\\[]*\\)[A-Za-z0-9_$/;\\[]+) in class L($QUALIFIED);")
    private val JVM_FIELD = Regex("(?:$QUALIFIED|$IDENTIFIER)")
    private val SENSITIVE = Regex("(?i)https?://|[?&=]|\\b(?:authorization|cookie|password|secret|bearer|token)\\b")
    private val UNSAFE_LABEL = Regex("[^A-Za-z0-9._+ -]")
    private val COMPATIBILITY_REASON = Regex(
        "(?:This plugin version requires Android API [0-9]{1,5} or newer|Plugin requires WizeStream version code [0-9]{1,10} or newer|Plugin requires (?:wizestream|pipepipe) API [0-9]{1,10}\\.[0-9]{1,10})"
    )
    private val HOST_ERRORS = setOf(
        "Package file missing",
        "Package does not match installed plugin",
        "Package has no Android code",
        "Service id is already registered",
        "Plugin package hash mismatch",
        "Invalid plugin package signature",
        "Cannot read plugin package",
        "Cannot hash plugin package",
        "The publisher key differs from the key trusted on first installation"
    )
}
