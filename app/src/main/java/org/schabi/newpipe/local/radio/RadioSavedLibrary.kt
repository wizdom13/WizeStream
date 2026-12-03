/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import java.text.Collator
import java.util.Locale
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

/** Null changes keep the latest value; a present logo with a null URL explicitly clears it. */
internal data class RadioStationMetadataChange(val name: String? = null, val logo: Logo? = null) {
    data class Logo(val url: String?)
}

// Older manually saved stations have no source field. Editing them must not invent directory provenance.
internal val RadioStation.canEditSavedMetadata: Boolean
    get() = source == DirectStreamDescriptor.Source.CUSTOM || source == DirectStreamDescriptor.Source.UNKNOWN

internal enum class RadioStationMove(val offset: Int) {
    UP(-1),
    DOWN(1)
}

internal enum class RadioSavedSortOrder {
    MANUAL,
    NAME;

    fun arrange(stations: List<RadioStation>, locale: Locale = Locale.getDefault()): List<RadioStation> {
        if (this == MANUAL) return stations.toList()
        val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        return stations.sortedWith { first, second ->
            collator.compare(first.name, second.name).takeIf { it != 0 } ?: first.url.compareTo(second.url)
        }
    }
}
