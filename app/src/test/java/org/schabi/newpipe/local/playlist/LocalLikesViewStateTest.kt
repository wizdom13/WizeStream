/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.playlist

import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.room.Room
import com.google.android.material.button.MaterialButton
import io.reactivex.rxjava3.android.plugins.RxAndroidPlugins
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.TestScheduler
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
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LocalLikesViewStateTest {
    private val io = TestScheduler()
    private val main = TestScheduler()
    private val databaseField = NewPipeDatabase::class.java.getDeclaredField("databaseInstance").apply { isAccessible = true }
    private var previousDatabase: Any? = null
    private lateinit var database: AppDatabase
    private lateinit var host: ActivityController<AppCompatActivity>
    private lateinit var root: FrameLayout
    private lateinit var controls: LocalLikesView
    private lateinit var button: MaterialButton
    private lateinit var store: LikedVideosStore
    private val activity get() = host.get()
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(activity)

    @Before
    fun setUp() {
        RxJavaPlugins.setIoSchedulerHandler { io }
        RxAndroidPlugins.setMainThreadSchedulerHandler { main }
        host = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity.setTheme(R.style.DarkTheme)
        host.setup().visible()
        preferences.edit().clear().commit()
        database = Room.inMemoryDatabaseBuilder(activity, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
        previousDatabase = databaseField.get(null)
        databaseField.set(null, database)
        store = LikedVideosStore(database, preferences, ProfileManager.getActiveProfileId(activity), "Liked videos")
        controls = LocalLikesView(activity)
        button = controls.getChildAt(0) as MaterialButton
        root = FrameLayout(activity).apply { addView(controls) }
        activity.setContentView(root)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        try {
            host.pause().stop().destroy()
            io.triggerActions()
            main.triggerActions()
        } finally {
            databaseField.set(null, previousDatabase)
            database.close()
            RxJavaPlugins.reset()
            RxAndroidPlugins.reset()
            preferences.edit().clear().commit()
        }
    }

    @Test
    fun firstStoredEmissionRestoresLikedAndUnlikedBindingsWithoutAnotherDatabaseChange() {
        val liked = source("liked")
        store.setLiked(requireNotNull(LocalLikeSource.from(liked)).stream, true)
        controls.bind(liked)
        assertFalse(button.isEnabled)
        drain()
        assertReady(true)

        controls.bind(source("unliked"))
        assertFalse(button.isEnabled)
        assertFalse(button.isChecked)
        drain()
        assertReady(false)

        controls.bind(liked)
        assertFalse(button.isEnabled)
        drain()
        assertReady(true)
    }

    @Test
    fun reattachmentAndVisibilityPreferenceRefreshRestoreTheSavedCheck() {
        val liked = source("reattached")
        store.setLiked(requireNotNull(LocalLikeSource.from(liked)).stream, true)
        controls.bind(liked)
        drain()
        assertReady(true)

        root.removeView(controls)
        root.addView(controls)
        drain()
        assertReady(true)

        val key = activity.getString(R.string.show_local_like_controls_key)
        preferences.edit().putBoolean(key, false).commit()
        assertEquals(View.GONE, controls.visibility)
        assertFalse(button.isEnabled)
        assertFalse(button.isChecked)
        preferences.edit().putBoolean(key, true).commit()
        drain()
        assertReady(true)
    }

    @Test
    fun pendingLikeAndUnlikeWritesStayDisabledUntilTheirStoredResultArrives() {
        controls.bind(source("toggle"))
        drain()
        assertReady(false)
        button.performClick()
        assertFalse(button.isEnabled)
        assertFalse(button.isChecked)
        drain()
        assertReady(true)

        button.performClick()
        assertFalse(button.isEnabled)
        assertTrue(button.isChecked)
        drain()
        assertReady(false)
    }

    private fun drain() {
        repeat(3) {
            io.triggerActions()
            main.triggerActions()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun assertReady(checked: Boolean) {
        assertTrue(button.isShown)
        assertTrue(button.isEnabled)
        assertEquals(checked, button.isChecked)
        assertEquals(activity.getString(if (checked) R.string.local_unlike_description else R.string.local_like_description), button.contentDescription)
    }

    private fun source(id: String) = StreamInfo(1, "https://example.org/$id", "https://example.org/$id", "Audio").apply {
        streamType = StreamType.AUDIO_STREAM
    }
}
