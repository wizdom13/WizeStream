/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import io.reactivex.rxjava3.core.Completable
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.ServiceHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SubscriptionBulkActionsTest {
    private lateinit var host: ActivityController<PodcastUrlDialogTest.Host>
    private lateinit var actions: SubscriptionBulkActions
    private lateinit var manager: SubscriptionManager
    private lateinit var channel: SubscriptionEntity

    @Before
    fun setup() {
        host = Robolectric.buildActivity(PodcastUrlDialogTest.Host::class.java).setup().visible()
        val activity = host.get()
        ServiceHelper.setSelectedServiceId(activity, ServiceList.YouTube.serviceId)
        val fragment = ContentFragment()
        activity.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment, "bulk").commitNow()
        manager = mock(SubscriptionManager::class.java)
        actions = SubscriptionBulkActions(fragment, manager)
        channel = SubscriptionEntity(uid = 1, serviceId = 0, name = "Selected", profileId = ProfileManager.getActiveProfileId(activity))
    }

    @After
    fun teardown() {
        actions.close()
        host.pause().stop().destroy()
    }

    @Test
    fun aConfirmationFromThePreviousSelectedServiceCannotUnsubscribeHiddenRows() {
        actions.confirm(listOf(channel))
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        ServiceHelper.setSelectedServiceId(host.get(), ServiceList.Podcasts.serviceId)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        verifyNoInteractions(manager)
    }

    @Test
    fun closingInvalidatesTheCapturedConfirmationCallback() {
        actions.confirm(listOf(channel))
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        actions.close()
        assertFalse(dialog.isShowing)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        verifyNoInteractions(manager)
    }

    @Test
    fun explicitAllRemainsValidAcrossServiceNavigationAndOnlyActsOnItsProfile() {
        `when`(manager.deleteSubscriptions(listOf(channel.uid))).thenReturn(Completable.complete())
        actions.confirm(listOf(channel, channel.copy(uid = 2, profileId = "another-profile")), SubscriptionServiceFilter.ALL_SERVICES)
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        ServiceHelper.setSelectedServiceId(host.get(), ServiceList.Podcasts.serviceId)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        verify(manager).deleteSubscriptions(listOf(channel.uid))
    }

    class ContentFragment : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = FrameLayout(requireContext())
    }
}
