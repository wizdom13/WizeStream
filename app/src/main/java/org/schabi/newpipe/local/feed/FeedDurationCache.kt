package org.schabi.newpipe.local.feed

import android.content.Context
import android.util.Log
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.App
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.ExtractionPrivacyScope

internal object FeedDurationCache {
    @JvmStatic
    fun remember(info: StreamInfo, scope: ExtractionPrivacyScope?) {
        if (scope == null || info.serviceId != ServiceList.YouTube.serviceId ||
            info.streamType != StreamType.VIDEO_STREAM || info.duration <= 0
        ) {
            return
        }

        val context = try {
            App.instance
        } catch (_: UninitializedPropertyAccessException) {
            return
        }
        if (!scope.isCurrent(context)) return
        val duration = info.duration
        val url = info.url
        val serviceId = info.serviceId
        Schedulers.io().scheduleDirect {
            if (!scope.isCurrent(context)) return@scheduleDirect
            runCatching {
                writeIfCurrent(context, NewPipeDatabase.getInstance(context), scope, serviceId, url, duration)
            }.onFailure { Log.w("FeedDurationCache", "Unable to save resolved feed duration", it) }
        }
    }

    /** Check after entering the write transaction, and retire a write if privacy changes mid-operation. */
    internal fun writeIfCurrent(
        context: Context,
        database: AppDatabase,
        scope: ExtractionPrivacyScope,
        serviceId: Int,
        url: String,
        duration: Long
    ): Int {
        if (!scope.isCurrent(context) || duration <= 0) return 0
        return try {
            database.runInTransaction<Int> {
                if (!scope.isCurrent(context)) return@runInTransaction 0
                val updated = database.streamDAO().fillMissingFeedDuration(serviceId, url, duration, scope.profileId)
                if (!scope.isCurrent(context)) throw RetiredExtraction()
                updated
            }
        } catch (_: RetiredExtraction) {
            0
        }
    }

    private class RetiredExtraction : RuntimeException()
}
