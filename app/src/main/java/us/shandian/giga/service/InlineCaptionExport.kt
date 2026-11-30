/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package us.shandian.giga.service

import android.content.Context
import android.os.Handler
import java.io.File
import java.util.function.BooleanSupplier
import org.schabi.newpipe.download.InlineCaptionSource
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.download.OfflineSponsorBlockStore
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.streams.io.StoredFileHelper
import org.schabi.newpipe.util.image.ExtractorImageCompat
import org.schabi.newpipe.util.image.ImageStrategy
import us.shandian.giga.get.InlineCaptionDownloadMission
import us.shandian.giga.get.InlineCaptionInputs
import us.shandian.giga.postprocessing.Postprocessing

/** Uses the already connected in-process manager; subtitle text never crosses Android Binder. */
internal object InlineCaptionExport {
    @JvmStatic
    fun submit(context: Context, manager: DownloadManager, storage: StoredFileHelper, info: StreamInfo, content: ByteArray, postprocessingName: String?, postprocessingArguments: Array<String>?, handler: Handler?, active: BooleanSupplier): Boolean {
        require(content.size in 1..InlineCaptionSource.MAX_BYTES) { "Inline captions must contain at most 4 MiB" }
        if (handler == null || !active.getAsBoolean()) {
            DownloadServiceSubmission.reportRejected(context)
            return false
        }
        Thread({
            try {
                val input = InlineCaptionInputs.stage(context, content)
                DownloadServiceSubmission.post(context, handler, active, {
                    try {
                        enqueue(context, manager, storage, info, input, postprocessingName, postprocessingArguments)
                    } catch (error: Exception) {
                        DownloadServiceSubmission.reportFailure(context, error)
                    }
                }, { input.delete() })
            } catch (error: Exception) {
                DownloadServiceSubmission.reportFailure(context, error)
            }
        }, "WizeStream-caption-input").start()
        return true
    }

    fun enqueue(context: Context, manager: DownloadManager, storage: StoredFileHelper, info: StreamInfo, input: File, postprocessingName: String?, postprocessingArguments: Array<String>?): InlineCaptionDownloadMission {
        try {
            return enqueuePrepared(context, manager, storage, info, input, postprocessingName, postprocessingArguments)
        } catch (error: Exception) {
            if (manager.pendingMissionsSnapshot.filterIsInstance<InlineCaptionDownloadMission>().none { it.inputFile == input }) input.delete()
            throw error
        }
    }

    private fun enqueuePrepared(context: Context, manager: DownloadManager, storage: StoredFileHelper, info: StreamInfo, input: File, postprocessingName: String?, postprocessingArguments: Array<String>?): InlineCaptionDownloadMission {
        require(postprocessingName == null || postprocessingName == Postprocessing.ALGORITHM_TTML_CONVERTER) { "Unsupported inline subtitle conversion" }
        val postprocessing = postprocessingName?.let {
            Postprocessing.getAlgorithm(it, postprocessingArguments, null).apply {
                setTemporalDir(DownloadManager.pickAvailableTemporalDir(context))
            }
        }
        val mission = InlineCaptionDownloadMission(input, storage, postprocessing).apply {
            source = info.url
            title = info.name.orEmpty()
            uploader = info.uploaderName.orEmpty()
            description = info.description?.content.orEmpty()
            uploadDate = info.uploadDate?.offsetDateTime()?.toString() ?: info.textualUploadDate.orEmpty()
            duration = info.duration
            tags = info.tags.joinToString("\n")
            thumbnailUrl = ImageStrategy.choosePreferredImage(ExtractorImageCompat.thumbnailImages(info)).orEmpty()
            offlineMetadata = OfflinePlaybackMetadata.capture(context, info, 's', source, null)
        }
        OfflineSponsorBlockStore.remove(context, storage.uri.toString())
        manager.startMission(mission)
        return mission
    }
}
