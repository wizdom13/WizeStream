/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.fragments.list.channel.ChannelFragment
import org.schabi.newpipe.fragments.list.search.SearchFragment
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.settings.tabs.TabsManager
import org.schabi.newpipe.testUtil.TestDatabase

@RunWith(AndroidJUnit4::class)
class PodcastSearchNavigationTest {
    @get:Rule val database = TestDatabase()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val requests = ConcurrentLinkedQueue<String>()
    private val directoryRequested = CountDownLatch(1)
    private val feedRequested = CountDownLatch(1)
    private lateinit var savedPreferences: Map<String, Any?>
    private lateinit var restoreDownloader: () -> Unit
    private lateinit var originalProfile: String
    private lateinit var fixtureProfile: String

    @Before
    fun setUp() {
        savedPreferences = listOf(
            context.getString(R.string.current_service_key),
            context.getString(R.string.saved_tabs_key),
            context.getString(R.string.search_button_behavior_key),
            context.getString(R.string.enable_search_history_key),
            IncognitoMode.KEY
        ).associateWith { preferences.all[it] }
        originalProfile = ProfileManager.getActiveProfileId(context)
        fixtureProfile = requireNotNull(ProfileManager.createProfile(context, "Podcast directory fixture")).id
        assertTrue(ProfileManager.setActiveProfile(context, fixtureProfile))
        val previousDownloader = NewPipe.getDownloader()
        val previousLocalization = NewPipe.getPreferredLocalization()
        val previousCountry = NewPipe.getPreferredContentCountry()
        restoreDownloader = { NewPipe.init(previousDownloader, previousLocalization, previousCountry) }
        NewPipe.init(
            object : Downloader() {
                override fun execute(request: Request): Response {
                    val url = request.url()
                    val uri = Uri.parse(url)
                    val body = when {
                        uri.host == "api.podcastindex.org" && uri.path == "/search" -> {
                            assertEquals(QUERY, uri.getQueryParameter("term"))
                            assertFalse(request.followRedirects())
                            assertEquals(setOf("Accept", "User-Agent"), request.headers().keys)
                            requests.add(url)
                            directoryRequested.countDown()
                            SEARCH_JSON
                        }

                        url == FEED_URL -> {
                            requests.add(url)
                            feedRequested.countDown()
                            FEED_XML
                        }

                        else -> throw IOException("This test permits only its synthetic directory and feed responses")
                    }
                    return Response(200, "fixture", emptyMap(), body, body.toByteArray(), url)
                }

                override fun executeAsync(request: Request, callback: AsyncCallback) = throw IOException("Unexpected asynchronous network request")
            },
            previousLocalization,
            previousCountry
        )
        ServiceHelper.setSelectedServiceId(context, ServiceList.Podcasts.serviceId)
        TabsManager.getManager(context).saveTabs(listOf(Tab.Type.FEED.tab))
        preferences.edit()
            .putString(context.getString(R.string.search_button_behavior_key), context.getString(R.string.search_button_behavior_current_tab_value))
            .putBoolean(context.getString(R.string.enable_search_history_key), true)
            .putBoolean(IncognitoMode.KEY, true).commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @After
    fun tearDown() {
        if (::restoreDownloader.isInitialized) restoreDownloader()
        if (::originalProfile.isInitialized) ProfileManager.setActiveProfile(context, originalProfile)
        if (::fixtureProfile.isInitialized) ProfileManager.deleteProfile(context, fixtureProfile)
        if (::savedPreferences.isInitialized) {
            preferences.edit().apply {
                savedPreferences.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Boolean -> putBoolean(key, value)
                        else -> remove(key)
                    }
                }
            }.commit()
        }
    }

    @Test(timeout = 60_000)
    fun localLibrarySearchStaysOfflineUntilGlobalSearchAndAResultOpensItsRssChannel() {
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW)).use { scenario ->
            try {
                waitFor(scenario, "The feed's local search action did not become available") { activity ->
                    activity.supportFragmentManager.executePendingTransactions()
                    val main = activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) as? MainFragment
                    main?.childFragmentManager?.executePendingTransactions()
                    val item = activity.findViewById<Toolbar>(R.id.toolbar)?.menu?.findItem(R.id.action_search)
                    main != null && main.childFragmentManager.fragments.any { it.view != null && it.isResumed } && item != null && main.onOptionsItemSelected(item)
                }
                onMain(scenario) { activity ->
                    activity.findViewById<EditText>(R.id.contextual_search_edit_text).setText(QUERY)
                    val action = activity.findViewById<ExtendedFloatingActionButton>(R.id.contextual_global_search_fab)
                    assertTrue(action.isShown)
                    assertEquals(context.getString(R.string.search_with_service_name, "Podcasts"), action.text.toString())
                }
                SystemClock.sleep(400) // Let the existing local-search debounce run.
                assertTrue("Typing into the local library filter must not search the directory", requests.isEmpty())
                onMain(scenario) { it.findViewById<View>(R.id.contextual_global_search_fab).performClick() }
                assertTrue("Explicit global search did not reach Podcast Index", directoryRequested.await(10, TimeUnit.SECONDS))
                waitFor(scenario, "The podcast directory result did not render") { activity ->
                    activity.supportFragmentManager.executePendingTransactions()
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) is SearchFragment &&
                        activity.findViewById<RecyclerView>(R.id.items_list)?.findViewHolderForAdapterPosition(0) != null
                }
                onMain(scenario) { activity ->
                    assertTrue(activity.findViewById<TextView>(R.id.podcast_search_notice).isShown)
                    assertEquals(context.getString(R.string.podcast_search_hint), activity.findViewById<EditText>(R.id.toolbar_search_edit_text).hint.toString())
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.search_downloaded_only).visibility)
                    assertEquals(fixtureProfile, ProfileManager.getActiveProfileId(activity))
                    assertTrue("Showing a directory result must not fetch its RSS feed", requests.none { it == FEED_URL })
                    val row = activity.findViewById<RecyclerView>(R.id.items_list).findViewHolderForAdapterPosition(0)!!.itemView
                    assertEquals(context.resources.getQuantityString(R.plurals.podcast_episodes, 1, Localization.localizeNumber(1)), row.findViewById<TextView>(R.id.itemAdditionalDetails).text.toString())
                    row.performClick()
                }
                assertTrue("Opening the show did not load its RSS feed", feedRequested.await(10, TimeUnit.SECONDS))
                waitFor(scenario, "Opening the show did not reach its ordinary channel page") { activity ->
                    activity.supportFragmentManager.executePendingTransactions()
                    activity.supportFragmentManager.findFragmentById(R.id.fragment_holder) is ChannelFragment &&
                        activity.findViewById<View>(R.id.channel_subscribe_button)?.isShown == true
                }
                assertTrue("Incognito must suppress directory search history", database.database.searchHistoryDAO().getAllDirectForProfile(fixtureProfile).isEmpty())
                assertEquals(1, requests.count { Uri.parse(it).host == "api.podcastindex.org" })
            } finally {
                onMain(scenario) { it.finish() }
            }
        }
    }

    private fun waitFor(scenario: ActivityScenario<MainActivity>, message: String, predicate: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var ready = false
        while (!ready && SystemClock.uptimeMillis() < deadline) {
            onMain(scenario) { ready = predicate(it) }
            if (!ready) SystemClock.sleep(50)
        }
        assertTrue(message, ready)
    }

    private fun onMain(scenario: ActivityScenario<MainActivity>, action: (MainActivity) -> Unit) {
        val completed = CountDownLatch(1)
        var failure: Throwable? = null
        Handler(Looper.getMainLooper()).post {
            try {
                scenario.onActivity { action(it) }
            } catch (error: Throwable) {
                failure = error
            } finally {
                completed.countDown()
            }
        }
        assertTrue("Activity callback did not complete", completed.await(10, TimeUnit.SECONDS))
        failure?.let { throw it }
    }

    companion object {
        private const val QUERY = "Podcast directory navigation fixture"
        private const val FEED_URL = "https://feeds.example.org/directory-navigation.xml"
        private const val SEARCH_JSON = """{"resultCount":1,"results":[{"kind":"podcast","collectionName":"Directory fixture show","artistName":"Fixture author","feedUrl":"https://feeds.example.org/directory-navigation.xml","trackCount":1}]}"""
        private const val FEED_XML = """<rss version="2.0"><channel><title>Directory fixture show</title><link>https://shows.example.org/</link><description>Fixture show</description><item><guid>episode-one</guid><title>First episode</title><enclosure url="https://media.example.org/episode.mp3" type="audio/mpeg"/></item></channel></rss>"""
    }
}
