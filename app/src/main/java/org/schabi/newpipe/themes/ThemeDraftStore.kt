package org.schabi.newpipe.themes

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.UUID

/** Keep large asset payloads out of the activity's Binder saved-state transaction. */
object ThemeDraftStore {
    fun save(context: Context, previous: String?, text: String?): String? {
        if (text == null) {
            remove(context, previous)
            return null
        }
        val id = previous?.takeIf(::valid) ?: UUID.randomUUID().toString()
        val directory = File(context.cacheDir, "theme-drafts").apply { mkdirs() }
        directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000 }?.forEach { it.delete() }
        val file = AtomicFile(File(directory, id))
        val output = file.startWrite()
        try {
            output.write(text.toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        return id
    }

    fun read(context: Context, id: String?): ThemePack? = try {
        if (id == null || !valid(id)) null else AtomicFile(File(File(context.cacheDir, "theme-drafts"), id)).openRead().use(ThemePack::read)
    } catch (_: Exception) {
        null
    }

    fun remove(context: Context, id: String?) {
        if (id != null && valid(id)) AtomicFile(File(File(context.cacheDir, "theme-drafts"), id)).delete()
    }

    private fun valid(id: String): Boolean = id.matches(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
}
