/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.comments

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.extractor.Image

/** One URL policy for inline pictures and the full-size viewer, including BiliBili CDN URLs. */
object CommentPictures {
    @JvmStatic
    fun displayable(pictures: Collection<Image>): List<Image> = pictures.asSequence()
        .mapNotNull { picture ->
            val url = normalizeUrl(picture.url) ?: return@mapNotNull null
            Image(url, picture.height, picture.width, picture.estimatedResolutionLevel)
        }
        .distinctBy(Image::getUrl)
        .take(10)
        .toList()

    internal fun normalizeUrl(value: String?): String? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2_048 } ?: return null
        val url = (if (text.startsWith("//")) "https:" + text else text).toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (url.isHttps) return url.toString()
        // BiliBili also returns HTTP artwork URLs; its CDN supports the same paths over TLS.
        val biliCdn = url.host == "hdslb.com" || url.host.endsWith(".hdslb.com") ||
            url.host == "bilibili.com" || url.host.endsWith(".bilibili.com")
        return if (biliCdn && url.port == 80) url.newBuilder().scheme("https").build().toString() else null
    }
}
