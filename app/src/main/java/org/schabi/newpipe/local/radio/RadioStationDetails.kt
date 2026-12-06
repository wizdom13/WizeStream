/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import org.schabi.newpipe.R
import org.schabi.newpipe.player.playqueue.DirectStreamDescriptor

internal object RadioStationDetails {
    fun label(station: RadioStation, string: (Int) -> String): String {
        if (station.details.isNotBlank()) return station.details
        val genres = RadioStationGenres.values(station).take(5).joinToString(", ")
        if (genres.isNotBlank()) return genres
        // File imports and manually added URLs share CUSTOM in existing saved data.
        // Do not invent a genre or distinguish origins that were never recorded.
        return string(
            if (station.source == DirectStreamDescriptor.Source.CUSTOM) {
                R.string.radio_custom_station_details
            } else {
                R.string.radio_generic_station_details
            }
        )
    }
}
