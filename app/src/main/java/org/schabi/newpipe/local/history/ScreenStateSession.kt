/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import android.os.Bundle
import java.util.LinkedList
import java.util.Queue
import java.util.UUID
import org.schabi.newpipe.util.SavedState
import org.schabi.newpipe.util.StateSaver

/** Keep private lists and pending playlist selections out of the disk-backed StateSaver. */
class ScreenStateSession(context: Context) {
    private val app = context.applicationContext
    private val incognito = IncognitoMode.isEnabled(app)
    private val ticket = IncognitoMode.captureSession(app, incognito)

    fun save(rotating: Boolean, previous: SavedState?, out: Bundle, owner: StateSaver.WriteRead): SavedState? {
        out.remove(StateSaver.KEY_SAVED_STATE)
        out.remove(ROTATION)
        if (!IncognitoMode.isSessionCurrent(app, ticket, incognito)) return null
        if (!incognito) return StateSaver.tryToSave(rotating, previous, out, owner)
        if (rotating) {
            val rows = LinkedList<Any?>()
            owner.writeTo(rows)
            if (rows.isNotEmpty()) {
                val key = UUID.randomUUID().toString()
                synchronized(rotations) {
                    if (!IncognitoMode.isSessionCurrent(app, ticket, true)) return null
                    if (rotations.size >= 16) rotations.remove(rotations.keys.first())
                    rotations[key] = rows
                    out.putString(ROTATION, key)
                }
            }
        }
        return null
    }

    fun restore(state: Bundle?, owner: StateSaver.WriteRead): SavedState? {
        if (state == null || !IncognitoMode.isSessionCurrent(app, ticket, incognito)) return null
        if (!incognito) return StateSaver.tryToRestore(state, owner)
        val key = state.getString(ROTATION) ?: return null
        val rows = synchronized(rotations) { rotations.remove(key) } ?: return null
        if (IncognitoMode.isSessionCurrent(app, ticket, true)) {
            try {
                owner.readFrom(rows)
            } catch (_: Exception) {
                // A stale or incompatible view must reload without logging private content.
                return null
            }
        }
        return null
    }

    companion object {
        private const val ROTATION = "private_rotation_handle"
        private val rotations = linkedMapOf<String, Queue<Any?>>()

        internal fun clearRotations() = synchronized(rotations) { rotations.clear() }
    }
}
