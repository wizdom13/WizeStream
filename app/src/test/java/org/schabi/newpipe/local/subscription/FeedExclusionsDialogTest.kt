/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceManager
import androidx.room.Room
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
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
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.DialogFeedExclusionsBinding
import org.schabi.newpipe.local.feed.FeedAllExclusions
import org.schabi.newpipe.local.subscription.dialog.FeedExclusionsDialog
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeedExclusionsDialogTest {
    private lateinit var host: ActivityController<FragmentActivity>
    private val context get() = host.get()
    private val profile = ProfileManager.DEFAULT_PROFILE_ID
    private lateinit var database: AppDatabase
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        host = Robolectric.buildActivity(FragmentActivity::class.java)
        context.setTheme(R.style.LightTheme)
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        host.setup().visible()
    }

    @After
    fun tearDown() {
        host.pause().stop().destroy()
        databaseField.set(null, previousDatabase)
        database.close()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    @Test
    fun searchSelectAllRestoreAndUndoUseTheRealDialogAndKeepSubscriptions() {
        val music = channel("Music")
        val news = channel("News")
        channel("Visible", exclude = false)
        val fragment = open()
        val dialog = fragment.requireDialog() as AlertDialog
        val views = binding(dialog)
        assertEquals(2, views.excludedChannelsList.adapter!!.itemCount)
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled)
        views.excludedChannelsQuery.setText("Music")
        assertEquals(1, views.excludedChannelsList.adapter!!.itemCount)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        views.excludedChannelsQuery.setText("News")
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(FeedAllExclusions.read(context, profile).isEmpty())
        assertEquals(3, database.subscriptionDAO().getAllDirectForProfile(profile).size)
        val undo = context.findViewById<View>(com.google.android.material.R.id.snackbar_action)
        assertTrue(undo.performClick())
        assertEquals(setOf(FeedExclusionSelection.key(music), FeedExclusionSelection.key(news)), FeedAllExclusions.read(context, profile))
    }

    @Test
    fun undoMergesUnrelatedEditsAndDoesNotCrossProfileSwitches() {
        val music = channel("Music")
        val news = channel("News")
        val actions = FeedExclusionActions(context, profile)
        val removed = actions.reinclude(setOf(FeedExclusionSelection.key(music), "missing"))
        assertEquals(setOf(FeedExclusionSelection.key(music)), removed)
        FeedAllExclusions.toggle(context, profile, news.serviceId, news.url!!)
        val fresh = channel("Fresh")
        actions.undo(removed)
        assertEquals(setOf(FeedExclusionSelection.key(music), FeedExclusionSelection.key(fresh)), FeedAllExclusions.read(context, profile))
        actions.reinclude(removed)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        assertTrue(ProfileManager.setActiveProfile(context, other.id))
        actions.undo(removed)
        assertEquals(setOf(FeedExclusionSelection.key(fresh)), FeedAllExclusions.read(context, profile))
        assertTrue(actions.reinclude(setOf(FeedExclusionSelection.key(fresh))).isEmpty())
        assertTrue(FeedAllExclusions.read(context, other.id).isEmpty())
    }

    @Test
    fun openManagerTracksChangedExclusionsAndClosesOnProfileSwitch() {
        val music = channel("Music")
        channel("News")
        val fragment = open()
        val dialog = fragment.requireDialog() as AlertDialog
        val views = binding(dialog)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        FeedAllExclusions.reinclude(context, profile, setOf(FeedExclusionSelection.key(music)))
        assertEquals(1, views.excludedChannelsList.adapter!!.itemCount)
        val other = requireNotNull(ProfileManager.createProfile(context, "Other"))
        ProfileManager.setActiveProfile(context, other.id)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertEquals(1, FeedAllExclusions.read(context, profile).size)
    }

    private fun open() = FeedExclusionsDialog.newInstance(profile).also {
        it.showNow(context.supportFragmentManager, "exclusions")
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun binding(dialog: AlertDialog) = DialogFeedExclusionsBinding.bind(dialog.findViewById<View>(R.id.feed_exclusions_content)!!)

    private fun channel(name: String, exclude: Boolean = true) = SubscriptionEntity(serviceId = 0, url = "https://example.com/$name", name = name, profileId = profile).apply {
        uid = database.subscriptionDAO().insert(this)
        if (exclude) FeedAllExclusions.toggle(context, profile, serviceId, url!!)
    }
}
