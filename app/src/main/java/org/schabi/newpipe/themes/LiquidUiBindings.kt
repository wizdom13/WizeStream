/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.preference.PreferenceManager
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.PlayerBinding

/** Decorate only known presentation containers. No list scans, video sampling or input changes. */
class LiquidUiBindings private constructor(private val manager: FragmentManager) :
    FragmentManager.FragmentLifecycleCallbacks(), AutoCloseable {
    override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
        bindPage(v)
    }

    override fun close() {
        manager.unregisterFragmentLifecycleCallbacks(this)
    }

    companion object {
        private data class SurfaceState(
            val original: Drawable?,
            val installed: Drawable,
            val settings: LiquidAppearanceSettings? = null,
            val radiusDp: Float? = null
        )

        @JvmStatic
        fun install(manager: FragmentManager, activityRoot: View): LiquidUiBindings {
            bindPage(activityRoot)
            return LiquidUiBindings(manager).also { binding ->
                manager.registerFragmentLifecycleCallbacks(binding, true)
                fun visit(current: FragmentManager) {
                    current.fragments.forEach { fragment ->
                        fragment.view?.let(::bindPage)
                        if (fragment.isAdded) visit(fragment.childFragmentManager)
                    }
                }
                visit(manager)
            }
        }

        private fun bindPage(root: View) {
            val settings = LiquidAppearance.read(root.context)
            if (settings.surface != SurfaceStyle.CLASSIC) {
                for (id in intArrayOf(
                    R.id.main_tab_layout,
                    R.id.feed_header,
                    R.id.radio_header,
                    R.id.tv_header,
                    R.id.playlist_category_controls,
                    R.id.detail_control_panel,
                    R.id.detail_secondary_control_panel
                )) {
                    root.findViewById<View>(id)?.let { surface(it, 18f) }
                }
                for (id in intArrayOf(
                    R.id.contextual_search_edit_text,
                    R.id.toolbar_search_field_surface,
                    R.id.radio_search_input,
                    R.id.tv_search_input
                )) {
                    root.findViewById<View>(id)?.let { surface(it, 24f) }
                }
                root.findViewById<View>(R.id.overlay_layout)?.let {
                    // The mini-player sheet already owns its expansion, clipping and opacity.
                    // Do not add a second layer of transparency to its existing alpha.
                    installSurface(it, LiquidSurfaces.create(it.context, settings.copy(transparency = 0), 20f))
                }
            }
            for (id in intArrayOf(
                R.id.subscription_floating_create,
                R.id.subscription_floating_search,
                R.id.contextual_global_search_fab,
                R.id.playlist_category_manage,
                R.id.playlist_edit_toggle,
                R.id.overlay_play_queue_button,
                R.id.overlay_play_pause_button
            )) {
                root.findViewById<View>(id)?.let(LiquidMotion::bindPress)
            }
        }

        @JvmStatic
        fun surface(view: View, radiusDp: Float) {
            val settings = LiquidAppearance.read(view.context)
            val old = view.getTag(R.id.liquid_surface_state) as? SurfaceState
            if (old != null && view.background === old.installed && old.settings == settings && old.radiusDp == radiusDp) return
            installSurface(view, LiquidSurfaces.create(view.context, settings, radiusDp), settings, radiusDp)
        }

        private fun installSurface(
            view: View,
            drawable: Drawable?,
            settings: LiquidAppearanceSettings? = null,
            radiusDp: Float? = null
        ) {
            val old = view.getTag(R.id.liquid_surface_state) as? SurfaceState
            if (old != null && view.background === old.installed) {
                replaceBackground(view, old.original)
            }
            view.setTag(R.id.liquid_surface_state, null)
            if (drawable != null) {
                val original = view.background
                replaceBackground(view, drawable)
                view.setTag(R.id.liquid_surface_state, SurfaceState(original, drawable, settings, radiusDp))
            }
        }

        private fun replaceBackground(view: View, drawable: Drawable?) {
            val start = view.paddingStart
            val top = view.paddingTop
            val end = view.paddingEnd
            val bottom = view.paddingBottom
            view.background = drawable
            view.setPaddingRelative(start, top, end, bottom)
        }

        private fun mediaSurface(view: View, settings: LiquidAppearanceSettings): Drawable? {
            if (settings.surface == SurfaceStyle.CLASSIC) return null
            // Playback chrome has white icons/text even in a light application palette.
            val opaque = settings.surface == SurfaceStyle.MINIMAL || LiquidAppearance.lowRam(view.context) ||
                LiquidAppearance.powerSaving(view.context)
            val requested = if (opaque) 100 else LiquidSurfaces.requestedOpacity(settings.transparency)
            val opacity = LiquidSurfaces.safeOpacity(Color.BLACK, Color.WHITE, requested)
            val density = view.resources.displayMetrics.density
            return GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(Color.BLACK, opacity * 255 / 100))
                cornerRadius = (if (settings.surface == SurfaceStyle.GLASS) 18f else 8f) * density
                if (settings.surface == SurfaceStyle.GLASS) setStroke(maxOf(1, density.toInt()), 0x40ffffff)
            }
        }

        @JvmStatic
        fun player(binding: PlayerBinding): PlayerStyle = PlayerStyle(binding)
    }

    /** The same player binding is used by main and popup modes and can outlive an activity. */
    class PlayerStyle internal constructor(private val binding: PlayerBinding) : AutoCloseable {
        private val preferences = PreferenceManager.getDefaultSharedPreferences(binding.root.context)
        private var closed = false
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in setOf(
                    LiquidAppearance.STYLE_KEY,
                    LiquidAppearance.TRANSPARENCY_KEY,
                    LiquidAppearance.MOTION_KEY
                )
            ) {
                binding.root.post { if (!closed) refresh() }
            }
        }

        init {
            preferences.registerOnSharedPreferenceChangeListener(listener)
            refresh()
        }

        private fun controls(): List<View> = listOf(
            binding.playPauseButton,
            binding.playPreviousButton,
            binding.playNextButton,
            binding.playbackSpeed,
            binding.listenModeButton,
            binding.volumeBoostButton,
            binding.queueButton,
            binding.fullScreenButton
        )

        fun refresh() {
            if (closed) return
            val settings = LiquidAppearance.read(binding.root.context)
            for (view in listOf(binding.primaryControls, binding.bottomControls)) {
                installSurface(view, mediaSurface(view, settings))
            }
            controls().forEach {
                LiquidMotion.clearPress(it)
                LiquidMotion.bindPress(it)
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            preferences.unregisterOnSharedPreferenceChangeListener(listener)
            listOf(binding.primaryControls, binding.bottomControls).forEach { installSurface(it, null) }
            controls().forEach {
                LiquidMotion.clearPress(it)
                LiquidMotion.clear(it)
            }
        }
    }
}
