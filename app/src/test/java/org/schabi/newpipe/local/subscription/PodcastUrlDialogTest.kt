/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.widget.EditText
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mockStatic
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.OpenServiceLinkDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PodcastUrlDialogTest {
    private lateinit var host: ActivityController<Host>
    private val activity get() = host.get()
    private val manager get() = activity.supportFragmentManager
    private lateinit var profileId: String

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(Host::class.java).setup().visible()
        profileId = ProfileManager.getActiveProfileId(activity)
    }

    @After
    fun tearDown() {
        ProfileManager.setActiveProfile(activity, profileId)
        host.pause().stop().destroy()
    }

    @Test
    fun serviceLinkEntryOpensTheExplicitPodcastChannel() {
        val feed = "https://shows.example.org/rss.xml?show=one&format=audio"
        OpenServiceLinkDialog.showForService(manager, ServiceList.Podcasts.serviceId, feed)
        val dialog = dialog()
        assertEquals(feed, field(dialog).text.toString())
        assertEquals(activity.getString(R.string.podcast_feed_url_hint), inputLayout(dialog).hint.toString())
        mockStatic(NavigationHelper::class.java).use { navigation ->
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            navigation.verify {
                NavigationHelper.openChannelFragment(manager, ServiceList.Podcasts.serviceId, RssLinks.channelUrl(feed), "")
            }
            navigation.verifyNoMoreInteractions()
        }
        assertFalse(dialog.isShowing)
    }

    @Test
    fun invalidOrCredentialBearingUrlsStayInTheDialogWithoutNavigating() {
        PodcastUrlDialog.showDialog(manager, profileId)
        val dialog = dialog()
        mockStatic(NavigationHelper::class.java).use { navigation ->
            for (url in listOf("not a URL", "file:///private/feed.xml", "https://name:secret@example.org/feed.xml")) {
                field(dialog).setText(url)
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                assertTrue(dialog.isShowing)
                assertNotNull(inputLayout(dialog).error)
            }
            field(dialog).setText("https://shows.example.org/feed.xml")
            assertEquals(null, inputLayout(dialog).error)
            navigation.verifyNoInteractions()
        }
    }

    @Test
    fun recreationKeepsTheDraftAndOriginalProfileCannotOpenAfterASwitch() {
        PodcastUrlDialog.showDialog(manager, profileId)
        field(dialog()).setText("https://shows.example.org/remember-me.xml")
        host.recreate()
        val restored = dialog()
        assertEquals("https://shows.example.org/remember-me.xml", field(restored).text.toString())
        val other = requireNotNull(ProfileManager.createProfile(activity, "Other podcast profile"))
        assertTrue(ProfileManager.setActiveProfile(activity, other.id))
        mockStatic(NavigationHelper::class.java).use { navigation ->
            restored.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            navigation.verifyNoInteractions()
        }
        assertFalse(restored.isShowing)
    }

    private fun dialog(): AlertDialog {
        manager.executePendingTransactions()
        // Dialog's onShow callback installs the validating button listener via the main looper.
        shadowOf(Looper.getMainLooper()).idle()
        return (manager.fragments.filterIsInstance<PodcastUrlDialog>().single().requireDialog() as AlertDialog)
            .also { assertTrue(it.isShowing) }
    }

    private fun inputLayout(dialog: AlertDialog): TextInputLayout = requireNotNull(dialog.findViewById(R.id.podcast_url_input_layout))

    private fun field(dialog: AlertDialog): EditText = requireNotNull(dialog.findViewById(R.id.dialogEditText))

    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.fragment_holder })
        }
    }
}
