/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.app.Application
import android.os.Looper
import android.text.Spanned
import android.text.style.URLSpan
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentSearchBinding
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.subscription.PodcastUrlDialog
import org.schabi.newpipe.local.subscription.PodcastUrlDialogTest
import org.schabi.newpipe.util.OpenServiceLinkDialog
import org.schabi.newpipe.util.ServiceSearchSupport

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PodcastSearchPresentationTest {
    private lateinit var host: ActivityController<PodcastUrlDialogTest.Host>
    private val activity get() = host.get()
    private val manager get() = activity.supportFragmentManager

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(PodcastUrlDialogTest.Host::class.java).setup().visible()
    }

    @After
    fun tearDown() {
        host.pause().stop().destroy()
    }

    @Test
    fun podcastSearchAdvertisesSearchInsteadOfTheFeedEntryFallback() {
        val item = PopupMenu(activity, View(activity)).menu.add("old")
        ServiceSearchSupport.configureAction(item, ServiceList.Podcasts.serviceId, false)
        assertEquals(activity.getString(R.string.search), item.title)
        assertFalse(OpenServiceLinkDialog.showIfSearchUnsupported(manager, ServiceList.Podcasts.serviceId, "science"))
        manager.executePendingTransactions()
        assertTrue(manager.fragments.isEmpty())
        // Explicit link entry remains available alongside directory search.
        OpenServiceLinkDialog.showForService(manager, ServiceList.Podcasts.serviceId, "https://feeds.example.org/show.xml")
        manager.executePendingTransactions()
        assertTrue(manager.fragments.single() is PodcastUrlDialog)
    }

    @Test
    fun attributionAndDisclosureStayAboveTheSuggestionsPanelAndDoNotExposeStreamOnlyFilters() {
        val fragment = SearchFragment.getInstance(ServiceList.Podcasts.serviceId, "")
        fragment.downloadedOnly = true
        fragment.durationOrder = SearchResultOrdering.LONGEST_FIRST
        fragment.minimumDuration = 100
        val binding = FragmentSearchBinding.inflate(activity.layoutInflater)
        PodcastSearchPresentation.configure(fragment, binding)
        binding.suggestionsPanel.visibility = View.VISIBLE
        activity.setContentView(binding.root)
        binding.root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.EXACTLY))
        binding.root.layout(0, 0, 1000, 1500)
        assertTrue(binding.podcastSearchNotice.isShown)
        assertTrue(binding.podcastSearchNotice.text.contains(activity.getString(R.string.podcast_search_attribution)))
        assertTrue(binding.podcastSearchNotice.text.contains(activity.getString(R.string.podcast_search_disclosure)))
        val content = binding.podcastSearchNotice.text as Spanned
        assertEquals(
            listOf("https://podcastindex.org/", "https://github.com/Podcastindex-org/legal/blob/main/PrivacyPolicy.md"),
            content.getSpans(0, content.length, URLSpan::class.java).map { it.url }
        )
        val noticeLocation = IntArray(2)
        val suggestionsLocation = IntArray(2)
        binding.podcastSearchNotice.getLocationOnScreen(noticeLocation)
        binding.suggestionsPanel.getLocationOnScreen(suggestionsLocation)
        assertTrue(suggestionsLocation[1] >= noticeLocation[1] + binding.podcastSearchNotice.height)
        assertTrue(binding.podcastSearchNotice.height > 0)
        assertEquals(View.GONE, binding.searchDownloadedOnly.visibility)
        assertFalse(fragment.downloadedOnly)
        assertEquals(SearchResultOrdering.SERVICE_ORDER, fragment.durationOrder)
        assertEquals(0L, fragment.minimumDuration)
    }

    @Test
    fun otherServicesKeepTheirSearchControlsAndDoNotShowPodcastAttribution() {
        val fragment = SearchFragment.getInstance(ServiceList.YouTube.serviceId, "")
        fragment.downloadedOnly = true
        val binding = FragmentSearchBinding.inflate(activity.layoutInflater)
        PodcastSearchPresentation.configure(fragment, binding)
        assertEquals(View.GONE, binding.podcastSearchNotice.visibility)
        assertEquals(View.VISIBLE, binding.searchDownloadedOnly.visibility)
        assertTrue(fragment.downloadedOnly)
        assertFalse(PodcastSearchPresentation.openFeedLinkIfRequested(manager, fragment.serviceId, "https://feeds.example.org/show.xml"))
    }

    @Test
    fun pastedFeedAndCredentialBearingUrlUseExplicitFeedEntryInsteadOfDirectorySearch() {
        assertFalse(PodcastSearchPresentation.openFeedLinkIfRequested(manager, ServiceList.Podcasts.serviceId, "science podcasts"))
        for (url in listOf("https://feeds.example.org/show.xml?token=private", "https://user:secret@feeds.example.org/show.xml", "file:///private/feed.xml")) {
            assertTrue(PodcastSearchPresentation.openFeedLinkIfRequested(manager, ServiceList.Podcasts.serviceId, url))
            manager.executePendingTransactions()
            shadowOf(Looper.getMainLooper()).idle()
            val fragment = manager.fragments.filterIsInstance<PodcastUrlDialog>().single()
            val dialog = fragment.requireDialog() as AlertDialog
            assertEquals(url, dialog.findViewById<EditText>(R.id.dialogEditText)!!.text.toString())
            fragment.dismissNow()
        }
    }
}
