/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.extractor.services.bilibili.extractors

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.comments.CommentPictures

/** A malformed picture must not discard the remaining pictures or the comment itself. */
object BilibiliCommentPictures {
    @JvmStatic
    fun parse(content: JsonObject): List<Image> = CommentPictures.displayable(
        content.getArray("pictures").orEmpty().mapNotNull { value ->
            val picture = value as? JsonObject ?: return@mapNotNull null
            runCatching {
                val url = picture.getString("img_src") ?: return@runCatching null
                val width = picture.getInt("img_width", -1).coerceAtLeast(-1)
                val height = picture.getInt("img_height", -1).coerceAtLeast(-1)
                Image(url, height, width, Image.ResolutionLevel.fromHeight(height))
            }.getOrNull()
        }
    )
}
