/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download.imports

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.FinishedMission
import us.shandian.giga.get.Mission

internal data class ImportedFile(val uri: Uri, val name: String, val mime: String, val bytes: Long, val timestamp: Long) {
    val key = ImportedDownloads.identity(uri)

    fun json() = JSONObject().put("uri", uri.toString()).put("name", name)
        .put("mime", mime).put("bytes", bytes).put("time", timestamp)
}

/** Display-only entry. It is never owned by the downloader or written to finished_missions. */
class ImportedDownload internal constructor(context: Context, val owner: String, internal val file: ImportedFile) : FinishedMission() {
    init {
        source = ""
        syncId = ""
        displayName = file.name
        title = file.name
        mimeType = file.mime
        length = file.bytes
        timestamp = file.timestamp
        kind = if (file.mime.startsWith("audio/")) 'a' else 'v'
        storage = object : StoredFileHelper(context.applicationContext, file.uri, file.mime) {
            override fun getName() = file.name
            override fun getType() = file.mime
            override fun delete() = false
            override fun existsAsFile() = runCatching { super.existsAsFile() }.getOrDefault(false)
        }
    }

    override fun delete() = false
}

object ImportedDownloads {
    // A document may be returned through multiple overlapping tree grants. The tree
    // prefix is access information and does not identify the underlying document.
    @Suppress("DEPRECATION")
    internal fun identity(uri: Uri): String {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        if (id != null) {
            if (uri.authority == "com.android.externalstorage.documents" && id.startsWith("primary:")) {
                return File(Environment.getExternalStorageDirectory(), id.substringAfter(':')).absolutePath
            }
            return uri.authority + "/" + id
        }
        return if (uri.scheme == "file") uri.path.orEmpty() else uri.toString()
    }

    internal fun managed(missions: List<Mission>): Set<String> = missions.mapNotNullTo(mutableSetOf()) {
        runCatching { identity(it.storage.uri) }.getOrNull()
    }

    private fun index(context: Context, owner: String) = AtomicFile(
        File(context.noBackupFilesDir, "imported-downloads-" + UUID.nameUUIDFromBytes(owner.toByteArray()) + ".json")
    )

    @Synchronized
    internal fun read(context: Context, owner: String): List<ImportedFile> {
        val json = try {
            index(context, owner).openRead().bufferedReader().use { it.readText() }
        } catch (_: java.io.FileNotFoundException) {
            return emptyList()
        }
        val items = JSONArray(json)
        return List(items.length()) { i ->
            val item = items.getJSONObject(i)
            ImportedFile(
                Uri.parse(item.getString("uri")),
                item.getString("name"),
                item.getString("mime"),
                item.getLong("bytes"),
                item.getLong("time")
            )
        }
    }

    @Synchronized
    private fun edit(context: Context, owner: String, change: (MutableMap<String, ImportedFile>) -> Unit) {
        check(ProfileManager.getActiveProfileId(context) == owner)
        val entries = read(context, owner).associateByTo(linkedMapOf()) { it.key }
        change(entries)
        val data = JSONArray(entries.values.map { it.json() }).toString().toByteArray()
        val file = index(context, owner)
        val output = file.startWrite()
        try {
            output.write(data)
            check(ProfileManager.getActiveProfileId(context) == owner)
            file.finishWrite(output)
        } catch (failure: Throwable) {
            file.failWrite(output)
            throw failure
        }
    }

    internal fun add(context: Context, owner: String, selected: List<ImportedFile>, managed: Set<String>): Int {
        var added = 0
        edit(context, owner) { entries ->
            for (file in selected) {
                if (file.key !in managed && entries.put(file.key, file) == null) added++
            }
        }
        return added
    }

    @JvmStatic
    fun remove(context: Context, item: ImportedDownload) = edit(context, item.owner) { it.remove(item.file.key) }

    @JvmStatic
    fun load(context: Context, owner: String, missions: List<Mission>): List<ImportedDownload> {
        val existing = managed(missions)
        return read(context, owner).filterNot { it.key in existing }.map { ImportedDownload(context, owner, it) }
    }

    @Synchronized
    fun forgetProfile(context: Context, owner: String) = index(context, owner).delete()
}
