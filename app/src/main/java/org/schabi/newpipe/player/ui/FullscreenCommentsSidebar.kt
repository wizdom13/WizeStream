package org.schabi.newpipe.player.ui

import androidx.fragment.app.FragmentActivity
import org.schabi.newpipe.extractor.comments.CommentsInfoItem

object FullscreenCommentsSidebar {
    const val TAG = "fullscreen_comments_sidebar"

    @JvmStatic
    fun supports(serviceId: Int, url: String): Boolean = try {
        val provider = org.schabi.newpipe.extractor.NewPipe.getService(serviceId)
        provider.serviceInfo.mediaCapabilities.contains(org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability.COMMENTS) &&
            org.schabi.newpipe.util.VimeoCommentsSupport.supportsUrl(serviceId, url)
    } catch (_: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
        false
    }

    @JvmStatic
    @JvmOverloads
    fun show(activity: FragmentActivity, serviceId: Int, url: String, title: String, creatorUrl: String? = null) {
        if (!supports(serviceId, url)) return
        val manager = activity.supportFragmentManager
        if (manager.isStateSaved || manager.isDestroyed) return
        val current = manager.findFragmentByTag(TAG) as? FullscreenCommentsDialog
        if (current?.dialog?.isShowing == true) return
        FullscreenCommentsDialog.newInstance(serviceId, url, title, creatorUrl = creatorUrl).show(manager, TAG)
    }

    @JvmStatic
    fun showLiveChat(activity: FragmentActivity, serviceId: Int, url: String, title: String) {
        val manager = activity.supportFragmentManager
        if (manager.isStateSaved || manager.isDestroyed) return
        val current = manager.findFragmentByTag(TAG) as? FullscreenCommentsDialog
        if (current?.dialog?.isShowing == true) return
        FullscreenCommentsDialog.newInstance(serviceId, url, title, true).show(manager, TAG)
    }

    @JvmStatic
    fun hide(activity: FragmentActivity): Boolean {
        val sidebar = activity.supportFragmentManager.findFragmentByTag(TAG) as? FullscreenCommentsDialog ?: return false
        sidebar.dismissAllowingStateLoss()
        return true
    }

    @JvmStatic
    fun showReplies(activity: FragmentActivity, comment: CommentsInfoItem): Boolean {
        val sidebar = activity.supportFragmentManager.findFragmentByTag(TAG) as? FullscreenCommentsDialog ?: return false
        if (sidebar.dialog?.isShowing != true || sidebar.childFragmentManager.isStateSaved) return false
        sidebar.showReplies(comment)
        return true
    }
}
