/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.player.recovery

import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONObject
import org.schabi.newpipe.database.history.dao.StreamHistoryDAO
import org.schabi.newpipe.player.playqueue.HistoryPlayQueue

/** Immutable ordered selection; its compressed representation is produced once on the IO worker. */
internal class HistoryRecoverySelection(val profile: String, private val ids: LongArray) {
    val size: Int get() = ids.size

    init {
        require(profile.isNotBlank() && size in 1..MAX_IDS)
    }

    private val encoded: String by lazy {
        val output = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(output)).use { data ->
            ids.forEach(data::writeLong)
        }
        Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    fun json(index: Int): JSONObject = JSONObject()
        .put("profile", profile).put("count", size).put("offset", index).put("ids", encoded)

    fun restore(dao: StreamHistoryDAO, owner: String, index: Int) = HistoryPlayQueue.start(
        dao,
        owner.also { require(it == profile) },
        ids,
        index
    )

    companion object {
        const val MAX_IDS = 100_000
        private const val MAX_ENCODED = 1_100_000

        fun parse(json: JSONObject): HistoryRecoveryState {
            val size = json.getInt("count")
            val index = json.getInt("offset")
            require(size in 1..MAX_IDS && index in 0 until size)
            val encoded = json.getString("ids")
            require(encoded.length in 1..MAX_ENCODED)
            val ids = DataInputStream(GZIPInputStream(ByteArrayInputStream(Base64.decode(encoded, Base64.NO_WRAP)))).use { data ->
                LongArray(size) { data.readLong().also { require(it > 0L) } }.also {
                    require(data.read() == -1)
                }
            }
            // Validate uniqueness without boxing all IDs or retaining a second selection.
            val ordered = ids.copyOf().apply { sort() }
            require((1 until size).none { ordered[it - 1] == ordered[it] })
            return HistoryRecoveryState(HistoryRecoverySelection(json.getString("profile"), ids), index)
        }
    }
}

internal data class HistoryRecoveryState(val selection: HistoryRecoverySelection, val index: Int) {
    init {
        require(index in 0 until selection.size)
    }
}
