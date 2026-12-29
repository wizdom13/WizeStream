/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util.external_communication

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.AttributeSet
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.player.CurrentPlaybackShare
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.ui.PlayerActionImageButton
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.image.ExtractorImageCompat
import org.schabi.newpipe.util.image.ImageStrategy

class ShareShortcutButton(context: Context, attrs: AttributeSet) :
    PlayerActionImageButton(context, attrs),
    SharedPreferences.OnSharedPreferenceChangeListener {
    var available = true
        set(value) {
            field = value
            if (isAttachedToWindow) refresh()
        }

    private var target: ComponentName? = null
    private var lookup: Disposable? = null
    private val stores = listOf(
        ShareShortcut.preferences(context),
        PreferenceManager.getDefaultSharedPreferences(context),
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE)
    )

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        stores.forEach { it.registerOnSharedPreferenceChangeListener(this) }
        refresh()
    }

    override fun onDetachedFromWindow() {
        stores.forEach { it.unregisterOnSharedPreferenceChangeListener(this) }
        clearTarget()
        super.onDetachedFromWindow()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        if (prefs !== stores[1] || key == null || key == IncognitoMode.KEY || key == ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY) {
            refresh()
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && isAttachedToWindow) refresh()
    }

    private fun clearTarget() {
        lookup?.dispose()
        lookup = null
        target = null
        visibility = GONE
        contentDescription = null
        setImageDrawable(null)
    }

    private fun refresh() {
        val component = if (available) ShareShortcut.current(context) else null
        if (target != component || component == null) clearTarget()
        if (component == null) return
        lookup?.dispose()
        val app = context.applicationContext
        lookup = Single.fromCallable {
            val info = checkNotNull(ShareShortcut.resolve(app, component))
            val pm = app.packageManager
            info.applicationInfo.loadIcon(pm) to info.applicationInfo.loadLabel(pm)
        }.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread()).subscribe({ (icon, label) ->
            if (component == ShareShortcut.current(context)) {
                target = component
                contentDescription = context.getString(R.string.share_shortcut_description, label)
                // Preserve the app's full-color icon, including adaptive icon backgrounds.
                imageTintList = null
                clearColorFilter()
                val original = icon.mutate()
                original.setTintList(null)
                original.clearColorFilter()
                setImageDrawable(original)
                visibility = VISIBLE
            }
        }, { clearTarget() })
    }

    fun shareCurrent(player: Player) {
        val item = player.currentItem ?: return
        if (item.isDirectMedia) return
        val link = CurrentPlaybackShare.timestampedUrlForItem(player, item) ?: item.url
        share(item.title, link, ExtractorImageCompat.thumbnailImages(item))
    }

    fun share(title: String, link: String, images: List<Image>) {
        val component = target ?: return
        val external = org.schabi.newpipe.local.subscription.PodcastExternalLinks.resolve(context, link)
        if (!ShareShortcut.isWebLink(external)) return
        if (component != ShareShortcut.current(context)) {
            clearTarget()
            return
        }
        if (ShareShortcut.resolve(context, component) != null) {
            val intent = ShareUtils.textIntent(context, title, external, ImageStrategy.choosePreferredImage(images))
            if (!ShareShortcut.isWebLink(intent.getStringExtra(Intent.EXTRA_TEXT))) return
            try {
                context.startActivity(intent.setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // The app was removed after resolution.
            } catch (_: SecurityException) {
                // The target is no longer accessible.
            }
        }
        clearTarget()
        ShareUtils.shareText(context, title, requireNotNull(external), images)
    }
}
