/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.SharedPreferences
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.net.URI
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginPackage

/** The catalog selected by the user and, when known, its explicitly selected project. */
data class PluginUpdateSource(val catalogUrl: String, val projectUrl: String? = null)

/**
 * A device-wide authorization snapshot, separate from the installed package receipt.
 * Source changes and uninstall advance [revision]; ordinary updates preserve it so a batch can
 * install several plugins. Removing and re-adding a source never restores an old authorization.
 */
data class ApprovedPluginUpdateSource(
    val pluginId: String,
    val publicKey: String,
    val source: PluginUpdateSource,
    val revision: Long,
    val direct: Boolean
)

/** All mutations are staged in PluginManager's existing preference transaction and lock. */
internal object PluginUpdateSources {
    private const val KEY_SOURCES = "approved_update_sources"
    private const val KEY_REVISION = "update_source_revision"

    data class DirectSource(val pluginId: String, val publicKey: String, val source: PluginUpdateSource)

    fun normalize(source: PluginUpdateSource): PluginUpdateSource = PluginUpdateSource(
        normalizeCatalog(source.catalogUrl),
        source.projectUrl?.let {
            PluginSourceResolver.canonicalProjectUrl(it)
                ?: throw PluginException("The update project must be a supported public GitHub or GitLab project")
        }
    )

    fun normalizeCatalog(url: String): String {
        val uri = URI(PluginLocalSources.requireRemoteUrl(url.trim())).normalize()
        val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
        return "https://${uri.host.lowercase()}$port${uri.rawPath.orEmpty().ifEmpty { "/" }}${uri.rawQuery?.let { "?$it" }.orEmpty()}"
    }

    fun revision(preferences: SharedPreferences): Long = preferences.getLong(KEY_REVISION, 0L)

    fun read(preferences: SharedPreferences): List<DirectSource> = try {
        val array = JsonParser.array().from(preferences.getString(KEY_SOURCES, "[]") ?: "[]")
        (0 until array.size).map { index ->
            val value = array.getObject(index)
            val pluginId = value.getString("pluginId")
            val publicKey = value.getString("publicKey")
            if (!PluginManifest.isValidPluginId(pluginId) || !PluginPackage.isValidPublicKey(publicKey)) {
                throw PluginException("Invalid plugin update identity")
            }
            DirectSource(
                pluginId,
                publicKey,
                normalize(PluginUpdateSource(value.getString("catalogUrl"), value.getString("projectUrl", null)))
            )
        }.also { records ->
            if (records.map { it.pluginId }.distinct().size != records.size) {
                throw PluginException("Duplicate plugin update identity")
            }
        }
    } catch (error: Exception) {
        throw PluginException("Cannot read approved plugin update sources", error)
    }

    fun approve(
        preferences: SharedPreferences,
        editor: SharedPreferences.Editor,
        pluginId: String,
        publicKey: String,
        source: PluginUpdateSource
    ) {
        val records = read(preferences).filter { it.pluginId != pluginId } + DirectSource(pluginId, publicKey, normalize(source))
        write(editor, records)
        invalidate(preferences, editor)
    }

    fun revoke(preferences: SharedPreferences, editor: SharedPreferences.Editor, pluginId: String) {
        // Corrupt optional consent data must not make uninstall or revocation unavailable.
        write(editor, runCatching { read(preferences) }.getOrDefault(emptyList()).filter { it.pluginId != pluginId })
        invalidate(preferences, editor)
    }

    fun removeRepository(preferences: SharedPreferences, editor: SharedPreferences.Editor, repositoryUrl: String) {
        if (!PluginLocalSources.isLocal(repositoryUrl)) {
            val catalog = normalizeCatalog(repositoryUrl)
            val project = PluginSourceResolver.canonicalProjectUrl(catalog)
            write(
                editor,
                runCatching { read(preferences) }.getOrDefault(emptyList()).filterNot {
                    it.source.catalogUrl == catalog || project != null && it.source.projectUrl == project
                }
            )
        }
        invalidate(preferences, editor)
    }

    fun invalidate(preferences: SharedPreferences, editor: SharedPreferences.Editor) {
        editor.putLong(KEY_REVISION, Math.addExact(revision(preferences), 1L))
    }

    private fun write(editor: SharedPreferences.Editor, sources: List<DirectSource>) {
        editor.putString(
            KEY_SOURCES,
            JsonWriter.string(
                JsonArray(
                    sources.map { record ->
                        JsonObject().apply {
                            put("pluginId", record.pluginId)
                            put("publicKey", record.publicKey)
                            put("catalogUrl", record.source.catalogUrl)
                            record.source.projectUrl?.let { put("projectUrl", it) }
                        }
                    }
                )
            )
        )
    }
}
