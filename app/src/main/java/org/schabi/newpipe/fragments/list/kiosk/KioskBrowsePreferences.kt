/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/**
 * Explicitly remembered provider selections, local to one profile, plugin and kiosk.
 * This store contains neither query text nor option labels, continuation tokens or results.
 * Call on IO. The UI must still revalidate loaded IDs against the current provider catalog.
 */
internal class KioskBrowsePreferences(
    context: Context,
    private val profileId: String,
    serviceKey: String,
    kioskId: String
) {
    private val app = context.applicationContext
    private val file: File

    init {
        require(ProfileManager.isCanonicalProfileId(profileId))
        require(validId(serviceKey) && validId(kioskId))
        val digest = MessageDigest.getInstance("SHA-256").digest("$serviceKey\u0000$kioskId".toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) } + ".json"
        file = File(profileDirectory(app, profileId), name)
    }

    fun read(): Map<String, List<String>>? = synchronized(lock) {
        if (!canRemember()) return@synchronized null
        try {
            val bytes = AtomicFile(file).openRead().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_BYTES)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            require(root.getInt("version") == 1)
            val groups = root.getJSONObject("groups")
            require(groups.length() <= MAX_GROUPS)
            val result = linkedMapOf<String, List<String>>()
            for (group in groups.keys()) {
                require(validId(group))
                val values = groups.getJSONArray(group)
                require(values.length() in 1..MAX_SELECTIONS)
                val ids = (0 until values.length()).map { values.get(it) as String }
                require(ids.all(::validId) && ids.distinct().size == ids.size)
                result[group] = ids
            }
            result.takeIf { canRemember() }
        } catch (_: Exception) {
            null
        }
    }

    /** Only call in response to explicit user consent to remember applied filters. */
    fun save(selections: Map<String, List<String>>): Boolean = synchronized(lock) {
        if (!canRemember()) return@synchronized false
        val atomic = AtomicFile(file)
        try {
            require(selections.size <= MAX_GROUPS)
            val groups = JSONObject()
            for ((group, ids) in selections) {
                require(validId(group))
                require(ids.size <= MAX_SELECTIONS && ids.all(::validId) && ids.distinct().size == ids.size)
                if (ids.isNotEmpty()) groups.put(group, JSONArray(ids))
            }
            if (!canRemember()) return@synchronized false
            if (groups.length() == 0) {
                atomic.delete()
                return@synchronized true
            }
            val bytes = JSONObject().put("version", 1).put("groups", groups).toString().toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_BYTES)
            val parent = requireNotNull(file.parentFile)
            if (!file.exists() && parent.listFiles().orEmpty().count { it.extension == "json" } >= MAX_FILES) return@synchronized false
            if (!parent.isDirectory && !parent.mkdirs()) return@synchronized false
            if (!canRemember()) return@synchronized false
            val output = atomic.startWrite()
            try {
                output.write(bytes)
                if (!canRemember()) {
                    atomic.failWrite(output)
                    return@synchronized false
                }
                atomic.finishWrite(output)
                true
            } catch (error: Exception) {
                atomic.failWrite(output)
                throw error
            }
        } catch (_: Exception) {
            false
        }
    }

    /** An explicit reset removes the current owner's saved choice, including in incognito. */
    fun forget(): Boolean = synchronized(lock) {
        if (!isOwner() || KidsMode.isEnabled(app)) return@synchronized false
        AtomicFile(file).delete()
        !file.exists() && !File(file.path + ".bak").exists() && !File(file.path + ".new").exists()
    }

    private fun isOwner(): Boolean = ProfileManager.getActiveProfileId(app) == profileId &&
        ProfileManager.getProfile(app, profileId) != null

    private fun canRemember(): Boolean = isOwner() && !KidsMode.isEnabled(app) && !IncognitoMode.isEnabled(app)

    companion object {
        private const val DIRECTORY = "kiosk-browse-preferences"
        private const val MAX_GROUPS = 12
        private const val MAX_SELECTIONS = 8
        private const val MAX_ID_LENGTH = 128
        private const val MAX_FILES = 128
        private const val MAX_BYTES = 64 * 1024
        private val lock = Any()

        private fun validId(value: String): Boolean = value.isNotBlank() && value.length <= MAX_ID_LENGTH && value.none(Char::isISOControl)

        private fun profileDirectory(context: Context, profileId: String) = File(File(context.noBackupFilesDir, DIRECTORY), profileId)

        fun clearProfile(context: Context, profileId: String) = synchronized(lock) {
            require(ProfileManager.isCanonicalProfileId(profileId))
            val folder = profileDirectory(context.applicationContext, profileId)
            check(!folder.exists() || folder.deleteRecursively()) { "Unable to clear remembered kiosk selections" }
        }
    }
}
