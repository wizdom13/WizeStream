package org.schabi.newpipe.player.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Display
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import org.schabi.newpipe.util.DeviceUtils

internal object AnchoredPlaybackDialog {
    // The service creates the player before it has a parent. Resolve the current host
    // at click time, including after moving the player to another window or display.
    @JvmStatic
    fun host(anchor: View): Activity? {
        if (!anchor.isAttachedToWindow) return null
        val root = anchor.rootView
        var view: View? = anchor
        while (view != null) {
            val activity = activity(view.context)
            if (activity != null && !activity.isFinishing && !activity.isDestroyed &&
                activity.window.peekDecorView() === root
            ) {
                return activity
            }
            view = view.parent as? View
        }
        return null
    }

    private tailrec fun activity(context: Context): Activity? = when {
        context is Activity -> context
        context is ContextWrapper && context.baseContext !== context -> activity(context.baseContext)
        else -> null
    }

    @JvmStatic
    fun desktopWindow(anchor: View): Boolean {
        val owner = host(anchor)
        return (anchor.display?.displayId ?: Display.DEFAULT_DISPLAY) != Display.DEFAULT_DISPLAY ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && owner?.isInMultiWindowMode == true) ||
            DeviceUtils.isDesktopMode(owner ?: anchor.context)
    }

    @JvmStatic
    @JvmOverloads
    fun show(anchor: View, dialog: AlertDialog, onDismiss: Runnable = Runnable {}): Boolean {
        if (!anchor.isAttachedToWindow || anchor.windowToken == null) return false
        val window = dialog.window ?: return false
        val owner = host(anchor)
        val canUseActivity = owner != null && activity(dialog.context) === owner
        val useActivity = canUseActivity && desktopWindow(anchor)
        val listener = PlayerPopupMenu.detachListener(dialog::dismiss)
        anchor.addOnAttachStateChangeListener(listener)
        dialog.setOnDismissListener {
            anchor.removeOnAttachStateChangeListener(listener)
            onDismiss.run()
        }

        fun tryShow(asActivity: Boolean): Boolean {
            if (!anchor.isAttachedToWindow || anchor.windowToken == null) return false
            // An Activity's WindowManager supplies the application token. An overlay
            // player has no Activity and needs the token of the actual parent window.
            window.attributes = window.attributes.apply {
                type = if (asActivity) {
                    WindowManager.LayoutParams.TYPE_APPLICATION
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
                }
                token = if (asActivity) null else anchor.windowToken
            }
            return try {
                dialog.show()
                true
            } catch (_: WindowManager.BadTokenException) {
                false
            } catch (_: WindowManager.InvalidDisplayException) {
                false
            }
        }

        if (tryShow(useActivity) || (canUseActivity && host(anchor) === owner && tryShow(!useActivity))) return true
        anchor.removeOnAttachStateChangeListener(listener)
        dialog.setOnDismissListener(null)
        dialog.dismiss()
        return false
    }
}
