/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.content.Context
import android.os.Bundle
import org.schabi.newpipe.local.history.IncognitoMode

/** A search screen retains its privacy classification for its lifetime. */
internal class SearchScreenPrivacy(context: Context) {
    private val context = context.applicationContext
    private val ticket = IncognitoMode.capturePublicSession(this.context)

    fun canPersist(): Boolean = IncognitoMode.isPublicSessionCurrent(context, ticket)

    companion object {
        private const val KEY = "private_search_service"

        @JvmStatic
        fun writeMarker(state: Bundle, serviceId: Int) {
            state.putInt(KEY, serviceId)
        }

        @JvmStatic
        fun restoredService(state: Bundle?): Int? = state?.takeIf { it.containsKey(KEY) }?.getInt(KEY)
    }
}
