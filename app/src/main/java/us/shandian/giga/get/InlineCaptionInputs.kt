/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.get

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import org.schabi.newpipe.download.InlineCaptionSource

/** Durable app-private inputs keep pending mission metadata small, including when paused. */
internal object InlineCaptionInputs {
    fun stage(context: Context, bytes: ByteArray): File {
        require(bytes.size in 1..InlineCaptionSource.MAX_BYTES) { "Inline captions must contain at most 4 MiB" }
        val directory = directory(context).apply { check(isDirectory || mkdirs()) { "Cannot create caption input directory" } }
        val file = File.createTempFile("caption-", ".utf8", directory)
        try {
            FileOutputStream(file).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    /** Called once after pending missions are restored, before new exports can be submitted. */
    @JvmStatic
    fun removeOrphans(context: Context, pending: List<DownloadMission>) {
        val retained = pending.filterIsInstance<InlineCaptionDownloadMission>().map { it.inputFile }.toSet()
        directory(context).listFiles().orEmpty().filter { it.isFile && it !in retained }.forEach { it.delete() }
    }

    @JvmStatic
    fun completed(mission: DownloadMission) {
        if (mission is InlineCaptionDownloadMission) mission.inputFile.delete()
    }

    private fun directory(context: Context) = File(context.filesDir, "inline_caption_inputs")
}
