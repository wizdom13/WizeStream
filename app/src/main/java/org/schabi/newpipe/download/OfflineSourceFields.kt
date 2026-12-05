/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import org.json.JSONObject

/** Optional bounded fields captured from the source, not guessed from file names. */
internal object OfflineSourceFields {
    fun normalize(value: String?): String? = value?.let {
        OfflineSourceTags.normalize(sequenceOf(it)).firstOrNull()
    }

    fun read(saved: JSONObject?, key: String): String? = normalize(saved?.opt(key) as? String)
}
