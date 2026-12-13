/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.media

/** All inputs that can change the selected local thumbnail or artwork. */
internal data class LocalMediaThumbnailKey(
    val contentUri: String,
    val mediaStoreId: Long,
    val isVideo: Boolean,
    val mimeType: String?,
    val thumbnailUri: String?
)

/** A binding is retired even when a recycled view is rebound to an identical cache key. */
internal class LocalMediaThumbnailRequest(val key: LocalMediaThumbnailKey) {
    fun owns(tag: Any?): Boolean = tag === this
}
