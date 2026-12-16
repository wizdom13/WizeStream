/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.profiles.ProfileManager

/**
 * FragmentManager, Bridge and the window hierarchy can all contribute private content.
 * Seal the final bundle after every contributor, before it leaves the activity.
 */
class ActivityStatePrivacy {
    private var publicTicket = -1L
    private var rotation: Rotation? = null

    private class Rotation(val owner: String, val ticket: Long, val state: Bundle)

    @Suppress("DEPRECATION")
    fun restore(activity: AppCompatActivity, incoming: Bundle?): Bundle? {
        return restoreState(activity, incoming, activity.lastCustomNonConfigurationInstance)
    }

    internal fun restoreState(context: Context, incoming: Bundle?, retained: Any?): Bundle? {
        publicTicket = IncognitoMode.capturePublicSession(context)
        val snapshot = retained as? Rotation
        if (snapshot != null && IncognitoMode.isSessionCurrent(context, snapshot.ticket, true) &&
            snapshot.owner == ProfileManager.getActiveProfileId(context)
        ) {
            return snapshot.state
        }
        if (incoming?.getBoolean(PRIVATE_STATE) == true || !IncognitoMode.isPublicSessionCurrent(context, publicTicket)) return null
        return incoming
    }

    fun seal(activity: AppCompatActivity, state: Bundle) = sealState(activity, state, activity.isChangingConfigurations)

    internal fun sealState(context: Context, state: Bundle, rotating: Boolean) {
        rotation = null
        if (IncognitoMode.isPublicSessionCurrent(context, publicTicket)) return
        if (rotating && IncognitoMode.isEnabled(context)) {
            rotation = Rotation(ProfileManager.getActiveProfileId(context), IncognitoMode.captureSession(context, true), Bundle(state))
        }
        state.clear()
        state.putBoolean(PRIVATE_STATE, true)
    }

    fun retain(): Any? = rotation.also { rotation = null }

    private companion object {
        const val PRIVATE_STATE = "wizestream.private_activity_state"
    }
}
