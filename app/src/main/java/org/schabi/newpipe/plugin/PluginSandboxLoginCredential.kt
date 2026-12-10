/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.SharedPreferences
import org.schabi.newpipe.extractor.plugin.PluginManifest

/**
 * Host-only credential for one approved login origin. Deliberately not a data class:
 * ordinary diagnostic rendering must not contain cookie values.
 */
internal class PluginSandboxLoginCredential private constructor(
    private val origin: String,
    private val header: String
) {
    fun headerFor(url: String): String? = header.takeIf { PluginSandboxBrokerPolicy.requestOrigin(url) == origin }

    fun sameAs(other: PluginSandboxLoginCredential?): Boolean = other != null && origin == other.origin && header == other.header

    companion object {
        private val COOKIE_NAME = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,128}")
        private const val MAX_HEADER = 8192
        private const val MAX_COOKIE = 4096

        /** Read only this installed plugin's approved named login cookie, never global cookies. */
        fun capture(
            manifest: PluginManifest,
            permissions: PluginSandboxPermissions,
            grant: PluginSandboxPermissions.Grant,
            preferences: SharedPreferences
        ): PluginSandboxLoginCredential? {
            if (!grant.login || permissions.restrict(grant) != grant) return null
            val login = manifest.login ?: return null
            val origin = permissions.loginOrigin ?: return null
            val stored = preferences.all[login.key] as? String ?: return null
            return parse(origin, login.cookie, stored)
        }

        internal fun parse(origin: String, name: String, stored: String): PluginSandboxLoginCredential? {
            if (PluginSandboxBrokerPolicy.canonicalOrigin(origin) != origin ||
                !COOKIE_NAME.matches(name) || stored.length !in 1..MAX_HEADER ||
                stored.any(Char::isISOControl)
            ) {
                return null
            }
            val matching = stored.split(';').map(String::trim).filter {
                it.substringBefore('=') == name && '=' in it
            }
            val value = matching.singleOrNull()?.substringAfter('=') ?: return null
            // Reject ambiguity or values that could alter cookie/header boundaries.
            if (value.length !in 1..MAX_COOKIE || value.any { it.code !in 0x21..0x7e || it in setOf('"', ',', ';', '\\') }) {
                return null
            }
            return PluginSandboxLoginCredential(origin, "$name=$value")
        }
    }
}
