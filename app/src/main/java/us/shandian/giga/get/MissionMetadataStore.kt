/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.get

import android.util.AtomicFile
import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/** Keep the previous serialized checkpoint until a complete replacement has been written. */
object MissionMetadataStore {
    private const val TAG = "MissionMetadataStore"

    @JvmStatic
    fun write(file: File, snapshot: Serializable): Boolean {
        val atomic = AtomicFile(file)
        var output: FileOutputStream? = null
        return try {
            val stream = atomic.startWrite()
            output = stream
            val objects = ObjectOutputStream(BufferedOutputStream(stream))
            objects.writeObject(snapshot)
            objects.flush()
            // AtomicFile owns and closes its stream after syncing and committing the replacement.
            atomic.finishWrite(stream)
            true
        } catch (error: Exception) {
            output?.let(atomic::failWrite)
            Log.w(TAG, "Could not persist pending download checkpoint", error)
            false
        }
    }

    @JvmStatic
    fun read(file: File): DownloadMission? = readSnapshot(file) as? DownloadMission

    internal fun readSnapshot(file: File): Any? = try {
        ObjectInputStream(BufferedInputStream(AtomicFile(file).openRead())).use { it.readObject() }
    } catch (error: Exception) {
        Log.w(TAG, "Could not restore pending download checkpoint", error)
        null
    }

    /** API 23 may leave only a legacy .bak; newer Android can leave an unfinished .new. */
    @JvmStatic
    fun pendingFiles(directory: File): Array<File>? = directory.listFiles()
        ?.asSequence()
        ?.filter { it.isFile && it.name != ".tmp" }
        ?.mapNotNull { file ->
            when {
                file.name.endsWith(".new") -> null
                file.name.endsWith(".bak") -> File(directory, file.name.removeSuffix(".bak"))
                else -> file
            }
        }
        ?.distinctBy { it.name }
        ?.toList()
        ?.toTypedArray()

    @JvmStatic
    fun exists(file: File): Boolean = checkpointFiles(file).any(File::exists)

    @JvmStatic
    fun delete(file: File): Boolean = checkpointFiles(file).map { !it.exists() || it.delete() }.all { it }

    private fun checkpointFiles(file: File): List<File> = listOf(
        File(file.path + ".new"),
        File(file.path + ".bak"),
        file
    )
}
