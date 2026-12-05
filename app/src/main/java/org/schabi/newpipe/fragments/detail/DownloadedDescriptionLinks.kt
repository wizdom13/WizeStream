/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService

/** Resolve the actual installed source service; unknown or conflicting sources stay selectable text. */
internal object DownloadedDescriptionLinks {
    fun sourceService(source: String?, sourceServiceId: Int?): StreamingService? {
        if (source.isNullOrBlank() || sourceServiceId == null || sourceServiceId < 0) return null
        return runCatching {
            NewPipe.getServiceByUrl(source).takeIf { it.serviceId == sourceServiceId }
        }.getOrNull()
    }
}
