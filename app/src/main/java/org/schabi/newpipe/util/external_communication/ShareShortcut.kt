/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.external_communication

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/** One local entry per profile. Absent means disabled, empty means waiting for a choice. */
object ShareShortcut {
    private const val FILE = "share_shortcuts"
    private data class Request(val profile: String, val session: Long, val action: String)

    // Only the most recent chooser may write. Process death discards outstanding requests.
    private var pending: Request? = null

    internal fun preferences(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @JvmStatic
    fun bind(fragment: PreferenceFragmentCompat) {
        val context = fragment.requireContext()
        val profile = ProfileManager.getActiveProfileId(context)
        val toggle = fragment.findPreference<SwitchPreferenceCompat>(context.getString(R.string.share_shortcut_key)) ?: return
        toggle.isChecked = preferences(context).contains(profile)
        toggle.isEnabled = !KidsMode.isEnabled(context) && !IncognitoMode.isEnabled(context)
        toggle.setOnPreferenceChangeListener { _, value ->
            if (profile != ProfileManager.getActiveProfileId(context) || KidsMode.isEnabled(context) || IncognitoMode.isEnabled(context)) {
                false
            } else {
                if (value == true) {
                    preferences(context).edit().putString(profile, "").apply()
                } else {
                    forgetProfile(context, profile)
                }
                true
            }
        }
    }

    fun forgetProfile(context: Context, profile: String) {
        if (pending?.profile == profile) pending = null
        preferences(context).edit().remove(profile).apply()
    }

    private fun eligible(context: Context): String? {
        if (IncognitoMode.isEnabled(context)) return null
        val profile = ProfileManager.activeProfileIdIfPresent(context) ?: return null
        return profile.takeIf { preferences(context).contains(it) && !KidsMode.isEnabled(context, it) }
    }

    internal fun current(context: Context): ComponentName? {
        val profile = eligible(context) ?: return null
        return ComponentName.unflattenFromString(preferences(context).getString(profile, "").orEmpty())
    }

    internal fun isWebLink(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
        return (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null
    }

    @JvmStatic
    fun observeChoice(context: Context, chooser: Intent, send: Intent) {
        val link = send.getStringExtra(Intent.EXTRA_TEXT) ?: return
        if (!isWebLink(link)) return
        val profile = eligible(context) ?: return
        val action = java.util.UUID.randomUUID().toString()
        pending = Request(profile, IncognitoMode.capturePublicSession(context), action)
        val callback = Intent(context, ShareChoiceReceiver::class.java).setAction(action)
        // Android fills in EXTRA_CHOSEN_COMPONENT. Keep this mutable intent explicit and single-use.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val token = PendingIntent.getBroadcast(context, 0, callback, PendingIntent.FLAG_ONE_SHOT or mutable)
        chooser.putExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER, token.intentSender)
    }

    internal fun chosen(context: Context, intent: Intent) {
        val request = pending?.takeIf { it.action == intent.action } ?: return
        pending = null
        if (request.profile != eligible(context) || !IncognitoMode.isPublicSessionCurrent(context, request.session)) return
        val component = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java) ?: return
        if (resolve(context, component) != null) {
            preferences(context).edit().putString(request.profile, component.flattenToString()).apply()
        }
    }

    @Suppress("DEPRECATION")
    internal fun resolve(context: Context, component: ComponentName) = if (component.packageName == context.packageName) {
        null
    } else {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(component.packageName)
        context.packageManager.queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }
            .firstOrNull {
                it.packageName == component.packageName && it.name == component.className &&
                    it.enabled && it.exported && it.applicationInfo.enabled && it.permission.isNullOrEmpty()
            }
    }
}

class ShareChoiceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ShareShortcut.chosen(context, intent)
    }
}
