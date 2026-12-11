/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginSetting
import org.schabi.newpipe.profiles.ProfileManager

/** Signed declarations are not permissions until the user approves them for this exact package. */
internal data class PluginSandboxPermissions(
    val origins: Set<String>,
    val preferences: Set<String>,
    val loginOrigin: String?
) {
    data class Grant(val origins: Set<String>, val preferences: Set<String>, val login: Boolean)

    fun restrict(grant: Grant): Grant {
        val allowed = grant.origins.intersect(origins)
        return Grant(allowed, grant.preferences.intersect(preferences), grant.login && loginOrigin != null && loginOrigin in allowed)
    }

    companion object {
        private const val MAX_ENTRIES = 32

        fun parse(manifest: PluginManifest, text: String): PluginSandboxPermissions {
            val root = JSONObject(text)
            if (!root.has("sandbox")) return PluginSandboxPermissions(emptySet(), emptySet(), null)
            val scope = root.getJSONObject("sandbox")
            val origins = strings(scope, "networkOrigins").map {
                requireNotNull(PluginSandboxBrokerPolicy.canonicalOrigin(it)) { "Invalid declared sandbox origin" }
            }.toSet()
            val declaredKeys = manifest.settings.map { it.key }.toSet() - manifest.login?.key.orEmpty()
            val preferences = strings(scope, "preferenceKeys")
            require(declaredKeys.containsAll(preferences))
            val login = if (scope.optBoolean("useLoginCookie", false)) {
                val origin = requireNotNull(manifest.login?.url?.let(PluginSandboxBrokerPolicy::requestOrigin))
                require(origin in origins)
                origin
            } else {
                null
            }
            return PluginSandboxPermissions(origins, preferences, login)
        }

        private fun strings(scope: JSONObject, key: String): Set<String> {
            if (!scope.has(key)) return emptySet()
            val array = scope.getJSONArray(key)
            require(array.length() <= MAX_ENTRIES)
            return (0 until array.length()).map { index ->
                (array.get(index) as? String)?.also {
                    require(it.length in 1..512 && it.none(Char::isISOControl))
                } ?: error("Invalid sandbox declaration")
            }.toSet()
        }

        /** Copy only explicitly approved declared values, never the login cookie key. */
        fun snapshot(manifest: PluginManifest, grant: Grant, preferences: SharedPreferences): Map<String, String?> {
            val stored = preferences.all
            return manifest.settings.asSequence()
                .filter { it.key in grant.preferences && it.key != manifest.login?.key }
                .associate { setting ->
                    val value = stored[setting.key]
                    val text = when (setting.type) {
                        PluginSetting.Type.BOOLEAN -> (value as? Boolean)?.toString() ?: setting.defaultValue
                        PluginSetting.Type.STRING -> (value as? String) ?: setting.defaultValue
                    }
                    require(text == null || text.length <= 4096)
                    setting.key to text
                }.also { values ->
                    require(values.size <= MAX_ENTRIES && values.entries.sumOf { it.key.length + (it.value?.length ?: 0) } <= 16 * 1024)
                }
        }
    }
}

/** Device-local consent, not a backed-up preference or an entitlement inherited by an update. */
internal class PluginSandboxGrantStore(context: Context) {
    private val app = context.applicationContext

    data class Authorization(val grant: PluginSandboxPermissions.Grant, internal val revision: Long)

    fun authorize(
        plugin: PluginManager.InstalledPlugin,
        profile: String,
        permissions: PluginSandboxPermissions
    ): Authorization? = synchronized(lock) {
        read(plugin, profile, permissions)?.let { Authorization(it, revision.get()) }
    }

    fun isCurrent(authorization: Authorization): Boolean = authorization.revision == revision.get()

    /** A rapid revoke/reapproval must not resurrect a previously authorized runtime. */
    fun observeRetirement(authorization: Authorization, retire: () -> Unit): AutoCloseable {
        val watcher = Watcher(authorization.revision, retire)
        watchers.add(watcher)
        retireIfStale(watcher)
        return AutoCloseable { watchers.remove(watcher) }
    }

    fun read(
        plugin: PluginManager.InstalledPlugin,
        profile: String,
        permissions: PluginSandboxPermissions
    ): PluginSandboxPermissions.Grant? = synchronized(lock) {
        try {
            val bytes = storage(plugin.pluginId, profile).openRead().use { input ->
                ByteArrayOutputStream().use { output ->
                    PluginLocalSources.copyLimited(input, output, MAX_BYTES, "Sandbox grant")
                    output.toByteArray()
                }
            }
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            if (json.getString("digest") != plugin.sha256 || json.getString("publisher") != plugin.publicKey) return null
            val grant = PluginSandboxPermissions.Grant(
                values(json.getJSONArray("origins")),
                values(json.getJSONArray("preferences")),
                json.getBoolean("login")
            )
            grant.takeIf { permissions.restrict(it) == it }
        } catch (_: Exception) {
            null
        }
    }

    fun save(
        plugin: PluginManager.InstalledPlugin,
        profile: String,
        permissions: PluginSandboxPermissions,
        grant: PluginSandboxPermissions.Grant
    ) = mutate {
        requireOwner(plugin, profile)
        require(permissions.restrict(grant) == grant)
        revision.incrementAndGet()
        val file = storage(plugin.pluginId, profile)
        val directory = requireNotNull(file.baseFile.parentFile)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create sandbox grant directory")
        val bytes = JSONObject().put("digest", plugin.sha256).put("publisher", plugin.publicKey)
            .put("origins", JSONArray(grant.origins.sorted()))
            .put("preferences", JSONArray(grant.preferences.sorted()))
            .put("login", grant.login).toString().toByteArray(Charsets.UTF_8)
        require(bytes.size.toLong() <= MAX_BYTES)
        val output = file.startWrite()
        try {
            requireOwner(plugin, profile)
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        check(read(plugin, profile, permissions) == grant)
    }

    fun revoke(plugin: PluginManager.InstalledPlugin, profile: String) = mutate {
        requireOwner(plugin, profile)
        revision.incrementAndGet()
        val file = storage(plugin.pluginId, profile)
        file.delete()
        check(!file.baseFile.exists())
    }

    private fun requireOwner(plugin: PluginManager.InstalledPlugin, profile: String) {
        require(PluginManager.canManage(app) && ProfileManager.getActiveProfileId(app) == profile)
        require(ProfileManager.getProfile(app, profile) != null)
        require(PluginManager.getInstalled(app).singleOrNull { it.pluginId == plugin.pluginId } == plugin)
        require(PluginManager.trustedPublisher(app, plugin.pluginId) == plugin.publicKey)
    }

    private fun storage(pluginId: String, profile: String): AtomicFile {
        val key = MessageDigest.getInstance("SHA-256").digest("$profile\u0000$pluginId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return AtomicFile(File(File(app.noBackupFilesDir, "plugin-sandbox-grants"), "$key.json"))
    }

    private fun values(array: JSONArray): Set<String> {
        require(array.length() <= 32)
        return (0 until array.length()).map { array.getString(it) }.toSet()
    }

    // Grant changes are infrequent. Retire all candidate sessions conservatively rather
    // than retain an unbounded revision map keyed by deleted plugins or profiles.
    private inline fun <T> mutate(block: () -> T): T {
        try {
            return synchronized(lock, block)
        } finally {
            // Retirement can cancel a broker or Binder session. Never invoke it while
            // holding the durable-grant lock used by authorization checks.
            watchers.forEach(::retireIfStale)
        }
    }

    private class Watcher(val revision: Long, val retire: () -> Unit)

    private fun retireIfStale(watcher: Watcher) {
        if (watcher.revision != revision.get() && watchers.remove(watcher)) {
            watcher.retire()
        }
    }

    private companion object {
        val lock = Any()
        val revision = AtomicLong()
        val watchers = CopyOnWriteArraySet<Watcher>()
        const val MAX_BYTES = 48L * 1024
    }
}
