/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.shortcuts

import android.content.Context
import android.content.Intent
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import java.util.WeakHashMap
import java.util.function.Supplier
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.fragments.detail.VideoDetailFragment
import org.schabi.newpipe.learning.LearningMode
import org.schabi.newpipe.local.radio.RadioPlaybackQueue
import org.schabi.newpipe.local.radio.RadioStation
import org.schabi.newpipe.local.tv.TvPlaybackQueue
import org.schabi.newpipe.local.tv.TvPlaylistStore
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.shortcuts.LauncherShortcutTarget.Kind
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ServiceVisibility
import org.schabi.newpipe.util.TvRemoteAction

object LauncherShortcuts {
    internal const val ACTION_OPEN = "org.schabi.newpipe.OPEN_LAUNCHER_SHORTCUT"
    internal const val EXTRA_ID = "org.schabi.newpipe.LAUNCHER_SHORTCUT_ID"

    // Accessed only on the main thread. Once removed, a request cannot become current again
    // even if the user returns to the same tab or player while its lookup is still running.
    private val pendingNavigation = WeakHashMap<MainActivity, Any>()

    @JvmStatic
    fun isShortcutIntent(intent: Intent?): Boolean = intent?.action == ACTION_OPEN && intent.hasExtra(EXTRA_ID)

    @JvmStatic
    fun addMenu(fragment: Fragment, menu: Menu, target: Supplier<LauncherShortcutTarget>) {
        val context = fragment.context ?: return
        val visible = fragment.requireActivity().supportFragmentManager.findFragmentById(R.id.fragment_holder)
        if (visible !== fragment && fragment.parentFragment !== visible) return
        val profile = ProfileManager.getActiveProfileId(context)
        menu.removeItem(R.id.launcher_shortcut_add)
        menu.add(Menu.NONE, R.id.launcher_shortcut_add, Menu.CATEGORY_SECONDARY, R.string.launcher_shortcut_add)
            .setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_NEVER)
            .setOnMenuItemClickListener {
                request(fragment, target.get(), profile)
                true
            }
    }

    fun installMenu(fragment: Fragment, target: () -> LauncherShortcutTarget) {
        (fragment.requireActivity() as MenuHost).addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) = addMenu(fragment, menu, Supplier { target() })
                override fun onMenuItemSelected(menuItem: MenuItem): Boolean = false
            },
            fragment.viewLifecycleOwner,
            Lifecycle.State.RESUMED
        )
    }

    fun request(fragment: Fragment, target: LauncherShortcutTarget, profileId: String = ProfileManager.getActiveProfileId(fragment.requireContext())) {
        val context = fragment.context ?: return
        if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy.allowUserSave(context)) return
        fragment.viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { pin(context, profileId, target) }
            val message = when (result) {
                PinResult.REQUESTED -> return@launch
                PinResult.UNSUPPORTED -> R.string.launcher_shortcut_unsupported
                PinResult.PROFILE_CHANGED -> R.string.launcher_shortcut_other_profile
                PinResult.INVALID -> R.string.launcher_shortcut_unavailable
                PinResult.FAILED -> R.string.launcher_shortcut_failed
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    internal fun pin(
        context: Context,
        profileId: String,
        target: LauncherShortcutTarget,
        publisher: ShortcutPublisher = AndroidShortcutPublisher
    ): PinResult {
        if (!target.isValid() || ProfileManager.getProfile(context, profileId) == null) return PinResult.INVALID
        if (ProfileManager.getActiveProfileId(context) != profileId) return PinResult.PROFILE_CHANGED
        val store = LauncherShortcutStore(context)
        val id = target.id(profileId)
        val previous = store.raw(id)
        return try {
            if (!publisher.isSupported(context)) return PinResult.UNSUPPORTED
            val shortcut = ShortcutInfoCompat.Builder(context, id)
                .setShortLabel(target.title.take(40))
                .setLongLabel(target.title)
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(
                    Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
                        .putExtra(EXTRA_ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                .build()
            if (ProfileManager.getActiveProfileId(context) != profileId) return PinResult.PROFILE_CHANGED
            if (!store.save(profileId, target)) return PinResult.FAILED
            if (publisher.request(context, shortcut)) {
                PinResult.REQUESTED
            } else {
                store.restore(id, previous)
                PinResult.UNSUPPORTED
            }
        } catch (_: Exception) {
            store.restore(id, previous)
            PinResult.FAILED
        }
    }

    @JvmStatic
    fun handleIntent(activity: MainActivity, intent: Intent): Boolean {
        if (!isShortcutIntent(intent)) return false
        beginNavigation(activity, intent)
        return true
    }

    @JvmStatic
    fun invalidateNavigation(activity: MainActivity) {
        pendingNavigation.remove(activity)
    }

    internal fun beginNavigation(
        activity: MainActivity,
        intent: Intent,
        resolve: suspend (Context, String) -> Lookup = { context, id -> lookup(context, id) },
        prepareDestination: suspend (MainActivity, StoredLauncherShortcut) -> (() -> Unit)? = { owner, stored -> prepare(owner, stored) }
    ): Job {
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        // The missing ID marks this intent consumed, so recreation keeps its restored screen.
        intent.removeExtra(EXTRA_ID)
        val request = Any()
        pendingNavigation[activity] = request
        // Wait until the initial home transaction has committed before taking the navigation
        // snapshot. Input or back cancels immediately, including before this first UI turn.
        return activity.lifecycleScope.launch {
            try {
                suspendCancellableCoroutine<Unit> { continuation ->
                    activity.window.decorView.post { if (continuation.isActive) continuation.resume(Unit) }
                }
                val manager = activity.supportFragmentManager
                fun current() = pendingNavigation[activity] === request && activity.intent === intent &&
                    !activity.isFinishing && !activity.isDestroyed && !manager.isStateSaved
                if (!current()) return@launch
                val navigation = navigationState(activity)
                val result = withContext(Dispatchers.IO) { resolve(activity, id) }
                if (!current() || navigationState(activity) != navigation) return@launch
                val stored = result.shortcut
                if (stored == null) {
                    toast(activity, result.error)
                    return@launch
                }
                val open = withContext(Dispatchers.IO) { prepareDestination(activity, stored) }
                if (!current() || navigationState(activity) != navigation ||
                    ProfileManager.getActiveProfileId(activity) != stored.profileId
                ) {
                    return@launch
                }
                if (open == null) {
                    toast(activity, R.string.launcher_shortcut_unavailable)
                } else {
                    activity.openRemoteDestination(TvRemoteAction.HOME)
                    open()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (pendingNavigation[activity] === request && activity.intent === intent && !activity.isFinishing && !activity.isDestroyed) {
                    toast(activity, R.string.launcher_shortcut_unavailable)
                }
            } finally {
                if (pendingNavigation[activity] === request) pendingNavigation.remove(activity)
            }
        }
    }

    private data class NavigationState(
        val fragment: Fragment?,
        val view: View?,
        val tab: Int?,
        val player: Fragment?,
        val playerView: View?,
        val playerUrl: String?,
        val playerState: Int?,
        val serviceId: Int,
        val music: Boolean,
        val profileId: String
    )

    private fun navigationState(activity: MainActivity): NavigationState {
        val fragment = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder)
        val tab = if (fragment is MainFragment) fragment.view?.findViewById<ViewPager>(R.id.pager)?.currentItem else null
        val player = activity.supportFragmentManager.findFragmentById(R.id.fragment_player_holder)
        val playerHolder: View? = activity.findViewById(R.id.fragment_player_holder)
        return NavigationState(
            fragment, fragment?.view, tab, player, player?.view, (player as? VideoDetailFragment)?.url,
            playerHolder?.let { BottomSheetBehavior.from(it).state }, ServiceHelper.getSelectedServiceId(activity),
            ServiceHelper.isYoutubeMusicMode(activity), ProfileManager.getActiveProfileId(activity)
        )
    }

    internal data class Lookup(val shortcut: StoredLauncherShortcut? = null, val error: Int = R.string.launcher_shortcut_unavailable)

    internal fun lookup(context: Context, id: String): Lookup {
        val stored = LauncherShortcutStore(context).read(id) ?: return Lookup()
        if (ProfileManager.getProfile(context, stored.profileId) == null) return Lookup()
        if (ProfileManager.getActiveProfileId(context) != stored.profileId) return Lookup(error = R.string.launcher_shortcut_other_profile)
        if (stored.target.kind in setOf(Kind.SERVICE, Kind.CHANNEL, Kind.PLAYLIST) && !providerAvailable(stored.target)) return Lookup()
        return Lookup(stored)
    }

    /** Resolve private local data off the UI thread, then use the normal restricted navigation path. */
    private fun prepare(activity: MainActivity, stored: StoredLauncherShortcut): (() -> Unit)? {
        val target = stored.target
        val manager = activity.supportFragmentManager
        if (target.kind in setOf(Kind.SERVICE, Kind.CHANNEL, Kind.PLAYLIST) && !providerAvailable(target)) return null
        return when (target.kind) {
            Kind.SERVICE -> {
                if (target.youtubeMusic && !ServiceVisibility.isYoutubeMusicVisible(activity) ||
                    !target.youtubeMusic && !ServiceVisibility.isVisible(activity, target.serviceId)
                ) {
                    return null
                }
                {
                    if (target.youtubeMusic) ServiceHelper.setYoutubeMusicMode(activity) else ServiceHelper.setSelectedServiceId(activity, target.serviceId)
                    NavigationHelper.openMainFragment(manager)
                }
            }

            Kind.CHANNEL -> {
                { NavigationHelper.openChannelFragment(manager, target.serviceId, target.url, target.title) }
            }

            Kind.PLAYLIST -> {
                { NavigationHelper.openPlaylistFragment(manager, target.serviceId, target.url, target.title) }
            }

            Kind.LOCAL_PLAYLIST -> {
                val playlist = NewPipeDatabase.getInstance(activity).playlistDAO().getPlaylistDirectForProfile(stored.profileId, target.playlistId) ?: return null
                val open = { NavigationHelper.openLocalPlaylistFragment(manager, playlist.uid, playlist.name.orEmpty()) }
                open
            }

            Kind.RADIO_PAGE -> {
                { NavigationHelper.openRadioFragment(manager) }
            }

            Kind.TV_PAGE -> {
                { NavigationHelper.openLiveTvFragment(manager) }
            }

            Kind.LEARNING -> if (LearningMode.isEnabled(activity)) {
                { NavigationHelper.openLearningDashboardFragment(manager) }
            } else {
                null
            }

            Kind.RADIO_STATION -> {
                val station = RadioStation.fromJson(org.json.JSONObject(target.radioJson)) ?: return null
                val queue = RadioPlaybackQueue.create(listOf(station), station, stored.profileId) ?: return null
                val open = { NavigationHelper.playOnBackgroundPlayer(activity, queue, false) }
                open
            }

            Kind.TV_STATION -> {
                val channel = TvPlaylistStore(activity, stored.profileId).read().playlists.asSequence()
                    .flatMap { it.channels.asSequence() }.firstOrNull { target.url in it.urls } ?: return null
                val queue = TvPlaybackQueue.create(listOf(channel), channel, target.url, stored.profileId) ?: return null
                val open = { NavigationHelper.playOnMainPlayer(activity, queue, false) }
                open
            }
        }
    }

    internal fun providerAvailable(target: LauncherShortcutTarget): Boolean = ServiceList.all().any {
        it.serviceId == target.serviceId && ServiceVisibility.keyForService(it.serviceId) == target.serviceKey
    }

    @JvmStatic
    fun forgetProfile(context: Context, profileId: String) = LauncherShortcutStore(context).forgetProfile(profileId)

    @JvmStatic
    fun invalidateLocalPlaylists(context: Context): Runnable = LauncherShortcutStore(context).invalidateLocalPlaylists()

    private fun toast(context: Context, message: Int) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    internal enum class PinResult { REQUESTED, UNSUPPORTED, PROFILE_CHANGED, INVALID, FAILED }
}

internal interface ShortcutPublisher {
    fun isSupported(context: Context): Boolean
    fun request(context: Context, shortcut: ShortcutInfoCompat): Boolean
}

private object AndroidShortcutPublisher : ShortcutPublisher {
    override fun isSupported(context: Context): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)
    override fun request(context: Context, shortcut: ShortcutInfoCompat): Boolean = ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
}
