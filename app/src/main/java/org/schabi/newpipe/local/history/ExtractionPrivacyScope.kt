/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.history

import android.content.Context
import org.schabi.newpipe.App
import org.schabi.newpipe.profiles.ProfileManager

/** Immutable admission for extraction-derived automatic work, not permission to persist private results. */
internal class ExtractionPrivacyScope private constructor(
    val profileId: String,
    private val ticket: Long
) {
    fun isCurrent(context: Context): Boolean = IncognitoMode.isPublicSessionCurrent(context, ticket) &&
        ProfileManager.getActiveProfileId(context) == profileId &&
        HistoryWriteScope.canWrite(context, profileId)

    companion object {
        @JvmStatic
        fun capture(): ExtractionPrivacyScope? {
            val context = try {
                App.instance
            } catch (_: UninitializedPropertyAccessException) {
                return null
            }
            return capture(context)
        }

        fun capture(context: Context): ExtractionPrivacyScope? {
            val ticket = IncognitoMode.capturePublicSession(context)
            if (ticket < 0) return null
            val profileId = ProfileManager.getActiveProfileId(context)
            return ExtractionPrivacyScope(profileId, ticket).takeIf { it.isCurrent(context) }
        }

        @JvmStatic
        fun current(scope: ExtractionPrivacyScope?): Boolean {
            if (scope == null) return false
            val context = try {
                App.instance
            } catch (_: UninitializedPropertyAccessException) {
                return false
            }
            return scope.isCurrent(context)
        }
    }
}
