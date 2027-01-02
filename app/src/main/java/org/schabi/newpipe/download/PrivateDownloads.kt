/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.content.Context
import android.net.Uri
import androidx.preference.PreferenceManager
import java.io.File
import org.schabi.newpipe.settings.NewPipeSettings
import org.schabi.newpipe.streams.io.StoredDirectoryHelper
import us.shandian.giga.service.DownloadManager

object PrivateDownloads {
    private const val AUDIO = "private-audio"
    private const val VIDEO = "private-video"

    @JvmStatic
    fun enabled(context: Context): Boolean = PreferenceManager.getDefaultSharedPreferences(context).getBoolean("private_downloads", false)

    @JvmStatic
    fun privateTag(tag: String?): Boolean = tag == AUDIO || tag == VIDEO

    private fun root(context: Context) = File(context.noBackupFilesDir, "downloads")

    internal fun owns(root: File, file: File): Boolean {
        val parent = file.canonicalFile.parentFile ?: return false
        return privateTag(parent.name) && parent.parentFile == root.canonicalFile
    }

    @JvmStatic
    fun owns(context: Context, uri: Uri?): Boolean = uri?.scheme == "file" && runCatching {
        owns(root(context), File(requireNotNull(uri.path)))
    }.getOrDefault(false)

    @JvmStatic
    fun destination(context: Context, tag: String, normal: StoredDirectoryHelper?): StoredDirectoryHelper? {
        if (!privateTag(tag) && !enabled(context)) return normal
        val target = if (tag == DownloadManager.TAG_AUDIO || tag == AUDIO) AUDIO else VIDEO
        return runCatching {
            val dir = File(root(context), target)
            check(dir.isDirectory || dir.mkdirs())
            StoredDirectoryHelper(context, Uri.fromFile(dir), target)
        }.getOrNull()
    }

    @JvmStatic
    fun accepts(context: Context, directory: StoredDirectoryHelper): Boolean = if (enabled(context)) {
        privateTag(directory.tag) && directory.isDirect && directory.canWrite()
    } else {
        !privateTag(directory.tag) && directory.isDirect != NewPipeSettings.useStorageAccessFramework(context)
    }

    internal fun hasSpace(available: Long, expected: Long): Boolean = available > maxOf(expected, 8L * 1024 * 1024)

    @JvmStatic
    fun checkSpace(context: Context, directory: StoredDirectoryHelper) {
        if (privateTag(directory.tag) && !hasSpace(directory.freeStorageSpace, 0)) {
            throw IllegalStateException(context.getString(org.schabi.newpipe.R.string.error_insufficient_storage))
        }
    }
}
