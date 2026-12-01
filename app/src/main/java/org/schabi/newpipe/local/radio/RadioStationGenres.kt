/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.radio

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale
import org.schabi.newpipe.R

internal object RadioStationGenres {
    private const val MAX_BYTES = 64 * 1024

    /** Keep structured metadata bounded without turning a cut-off tag into another genre. */
    fun forStorage(value: String): String {
        var start = 0
        var end = 0
        var bytes = 0
        while (start < value.length) {
            val separator = value.indexOf(',', start)
            val next = if (separator < 0) value.length else separator
            val delimiterBytes = if (start == 0) 0 else 1
            val remaining = MAX_BYTES - bytes - delimiterBytes
            if (next - start > remaining) break
            val tagBytes = value.substring(start, next).toByteArray(Charsets.UTF_8).size
            if (tagBytes > remaining) break
            bytes += delimiterBytes + tagBytes
            end = next
            if (separator < 0) break
            start = separator + 1
        }
        return value.substring(0, end)
    }

    fun values(station: RadioStation): List<String> = forStorage(station.genres).split(',').asSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase(Locale.ROOT) }
        .toList()

    fun show(context: Context, station: RadioStation, select: (String) -> Unit) {
        val genres = values(station)
        if (genres.isEmpty()) return
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.radio_station_genres, station.name))
            .setItems(genres.toTypedArray()) { _, index -> select(genres[index]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
