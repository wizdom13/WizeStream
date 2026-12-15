/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.themes

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import androidx.viewpager.widget.ViewPager
import com.google.android.material.color.MaterialColors
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.tabs.TabLayout
import kotlin.math.abs
import org.schabi.newpipe.R

/** A selection halo never changes a native control's touch area, alpha, focus or listener. */
object LiquidMotion {
    internal data class Plan(val duration: Long, val bubble: Boolean)

    internal fun plan(style: MotionStyle, animationsEnabled: Boolean, constrained: Boolean): Plan? {
        if (!animationsEnabled || constrained) return null
        return when (style) {
            MotionStyle.BUBBLE -> Plan(280L, true)
            MotionStyle.SMOOTH -> Plan(180L, false)
            else -> null
        }
    }

    private fun systemAnimationsEnabled(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }

    private fun currentPlan(context: Context): Plan? = plan(
        LiquidAppearance.read(context).motion,
        systemAnimationsEnabled(context),
        LiquidAppearance.lowRam(context) || LiquidAppearance.powerSaving(context) ||
            org.schabi.newpipe.util.DeviceUtils.isTv(context)
    )

    @JvmStatic
    fun selectNavigation(navigation: NavigationBarView, itemId: Int) {
        val old = navigation.getTag(R.id.liquid_selected_item) as? Int
        navigation.setTag(R.id.liquid_selected_item, itemId)
        if (old == null || old == itemId) return
        (navigation.getTag(R.id.liquid_selected_view) as? View)?.let(::clear)
        val target = navigation.findViewById<View>(itemId) ?: return
        navigation.setTag(R.id.liquid_selected_view, target)
        pulse(target)
    }

    @JvmStatic
    fun clearNavigation(navigation: NavigationBarView) {
        (navigation.getTag(R.id.liquid_selected_view) as? View)?.let(::clear)
        navigation.setTag(R.id.liquid_selected_view, null)
        navigation.setTag(R.id.liquid_selected_item, null)
    }

    @JvmStatic
    fun selectTab(owner: TabLayout, tab: TabLayout.Tab) {
        val old = owner.getTag(R.id.liquid_selected_item) as? Int
        owner.setTag(R.id.liquid_selected_item, tab.position)
        if (old == null || old == tab.position) return
        (owner.getTag(R.id.liquid_selected_view) as? View)?.let(::clear)
        owner.setTag(R.id.liquid_selected_view, tab.view)
        pulse(tab.view)
    }

    @JvmStatic
    fun bindPageTransitions(pager: ViewPager) {
        if (currentPlan(pager.context) == null) {
            clearPageTransitions(pager)
            return
        }
        if (pager.getTag(R.id.liquid_page_motion) != null) return
        val motion = PageMotion()
        pager.setTag(R.id.liquid_page_motion, motion)
        pager.setPageTransformer(false, motion)
    }

    @JvmStatic
    fun clearPageTransitions(pager: ViewPager) {
        val motion = pager.getTag(R.id.liquid_page_motion) as? PageMotion ?: return
        pager.setPageTransformer(false, null)
        pager.setTag(R.id.liquid_page_motion, null)
        motion.restore()
    }

    internal class PageMotion : ViewPager.PageTransformer {
        private class Alpha(var original: Float, var applied: Float)

        private val pages = java.util.WeakHashMap<View, Alpha>()

        override fun transformPage(page: View, position: Float) {
            val state = pages.getOrPut(page) { Alpha(page.alpha, page.alpha) }
            if (page.alpha != state.applied) state.original = page.alpha
            state.applied = state.original * pageAlpha(position)
            page.alpha = state.applied
        }

        fun restore() {
            for ((page, state) in pages) {
                if (page.alpha == state.applied) page.alpha = state.original
            }
            pages.clear()
        }
    }

    internal fun pageAlpha(position: Float): Float = 1f - 0.14f * abs(position).coerceIn(0f, 1f)

    /** Native pressed-state ripple, without installing or replacing any touch/click listeners. */
    @JvmStatic
    fun bindPress(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || currentPlan(view.context)?.bubble != true || view.foreground != null) return
        val color = MaterialColors.getColor(view, com.google.android.material.R.attr.colorPrimary, Color.WHITE)
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 28f * view.resources.displayMetrics.density
            setColor(Color.WHITE)
        }
        val ripple = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 36)), null, mask)
        view.foreground = ripple
        view.setTag(R.id.liquid_press_ripple, ripple)
    }

    @JvmStatic
    fun clearPress(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val installed = view.getTag(R.id.liquid_press_ripple)
        if (installed != null && view.foreground === installed) view.foreground = null
        view.setTag(R.id.liquid_press_ripple, null)
    }

    @JvmStatic
    fun pulse(view: View) {
        val motion = currentPlan(view.context) ?: return
        if (!view.isAttachedToWindow || !view.isShown || view.width <= 0 || view.height <= 0) return
        clear(view)
        val color = MaterialColors.getColor(view, com.google.android.material.R.attr.colorPrimary, Color.WHITE)
        val pulse = SelectionPulse(view, color, motion)
        view.setTag(R.id.liquid_motion_pulse, pulse)
        pulse.start()
    }

    @JvmStatic
    fun clear(view: View) {
        (view.getTag(R.id.liquid_motion_pulse) as? SelectionPulse)?.close()
    }

    private class SelectionPulse(
        private val target: View,
        private val color: Int,
        private val plan: Plan
    ) : Drawable(), View.OnAttachStateChangeListener {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = plan.duration
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                fraction = it.animatedValue as Float
                invalidateSelf()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = remove()
            })
        }
        private var fraction = 0f
        private var removed = false

        fun start() {
            setBounds(0, 0, target.width, target.height)
            target.overlay.add(this)
            target.addOnAttachStateChangeListener(this)
            animator.start()
        }

        override fun draw(canvas: Canvas) {
            val density = target.resources.displayMetrics.density
            val inset = 3f * density
            val width = (bounds.width() - inset * 2).coerceAtLeast(0f)
            val height = (bounds.height() - inset * 2).coerceAtLeast(0f)
            val scale = if (plan.bubble) 0.68f + 0.32f * fraction else 1f
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            rect.set(cx - width * scale / 2, cy - height * scale / 2, cx + width * scale / 2, cy + height * scale / 2)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            paint.color = ColorUtils.setAlphaComponent(color, (150 * (1f - fraction)).toInt().coerceIn(0, 150))
            canvas.drawRoundRect(rect, rect.height() / 2, rect.height() / 2, paint)
        }

        fun close() {
            animator.cancel()
            remove()
        }

        private fun remove() {
            if (removed) return
            removed = true
            target.overlay.remove(this)
            target.removeOnAttachStateChangeListener(this)
            if (target.getTag(R.id.liquid_motion_pulse) === this) target.setTag(R.id.liquid_motion_pulse, null)
        }

        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = close()
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Android")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
