// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.player.resolver

import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

/** Let PlayerErrorController refresh a rejected VOD URL after Media3's first immediate retry. */
internal object YoutubeVodLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        val rejection = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException
        if (loadErrorInfo.errorCount >= 2 && loadErrorInfo.mediaLoadData.dataType == C.DATA_TYPE_MEDIA &&
            rejection != null && (rejection.responseCode == 403 || rejection.responseCode == 410) &&
            rejection.dataSpec.position > 0
        ) {
            // Progressive retries can reopen at a later offset than the original load event.
            val uri = rejection.dataSpec.uri
            val host = uri.host?.lowercase()
            if (uri.path == "/videoplayback" && (host == "googlevideo.com" || host?.endsWith(".googlevideo.com") == true)) {
                return C.TIME_UNSET
            }
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}
