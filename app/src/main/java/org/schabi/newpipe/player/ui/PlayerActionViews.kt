/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.ui

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageButton
import org.schabi.newpipe.R
import org.schabi.newpipe.views.NewPipeTextView

/** The original control keeps its ID, listeners, layout parameters and availability updates. */
open class PlayerActionImageButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.imageButtonStyle
) : AppCompatImageButton(context, attrs, defStyleAttr) {
    // View constructors may call setVisibility before this delegate has been initialized.
    private val actionVisibility: PlayerActionVisibilityDelegate? =
        PlayerActionVisibilityDelegate(this) { super.setVisibility(it) }.also { it.refresh() }

    internal fun useSession(hidden: Set<String>?) {
        actionVisibility?.sessionHidden = hidden
    }

    override fun setVisibility(visibility: Int) {
        actionVisibility?.setVisibility(visibility) ?: super.setVisibility(visibility)
    }

    protected fun setVisibilityRequired(required: Boolean) {
        actionVisibility?.setRequired(required)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        actionVisibility?.attach()
    }

    override fun onDetachedFromWindow() {
        actionVisibility?.detach()
        super.onDetachedFromWindow()
    }
}

/** Hiding Listen only removes its entry action; an active session keeps its way back to video. */
class ListenModeButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.imageButtonStyle
) : PlayerActionImageButton(context, attrs, defStyleAttr) {
    fun setListening(listening: Boolean) {
        isActivated = listening
        contentDescription = context.getString(if (listening) R.string.exit_listen_mode else R.string.enter_listen_mode)
        setVisibilityRequired(listening)
    }
}

open class PlayerActionTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : NewPipeTextView(context, attrs, defStyleAttr) {
    private val actionVisibility: PlayerActionVisibilityDelegate? =
        PlayerActionVisibilityDelegate(this) { super.setVisibility(it) }.also { it.refresh() }

    internal fun useSession(hidden: Set<String>?) {
        actionVisibility?.sessionHidden = hidden
    }

    override fun setVisibility(visibility: Int) {
        actionVisibility?.setVisibility(visibility) ?: super.setVisibility(visibility)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        actionVisibility?.attach()
    }

    override fun onDetachedFromWindow() {
        actionVisibility?.detach()
        super.onDetachedFromWindow()
    }
}
