// SPDX-License-Identifier: GPL-3.0-or-later
package org.schabi.newpipe.settings.notifications

import android.app.Activity
import android.app.Application
import android.content.DialogInterface
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.room.Room
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.schabi.newpipe.R
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.fragments.list.channel.ChannelNotificationBell

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ChannelNotificationsTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun bulkChangesRequireExplicitConsentForBothDirections() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get().apply { setTheme(R.style.LightTheme) }
        controller.setup()
        try {
            for (mode in listOf(NotificationMode.DISABLED, NotificationMode.ENABLED)) {
                var writes = 0
                val cancel = confirmChannelModes(activity, mode, 123) { writes++ }
                assertEquals(true, cancel.findViewById<TextView>(android.R.id.message)!!.text.contains("123"))
                cancel.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(0, writes)
                val confirm = confirmChannelModes(activity, mode, 1) { writes++ }
                val button = confirm.getButton(DialogInterface.BUTTON_POSITIVE)
                val label = if (mode == NotificationMode.ENABLED) R.string.channel_notification_bulk_enable else R.string.channel_notification_bulk_disable
                assertEquals(activity.getString(label), button.text.toString())
                button.performClick()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(1, writes)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun incompleteMetadataDoesNotHideTheRestOfTheList() {
        val rows = notificationRows(
            listOf(SubscriptionEntity(url = null), SubscriptionEntity(serviceId = 0, url = "fallback"), SubscriptionEntity(serviceId = 0, url = "url", name = "Title"))
        )
        assertEquals(listOf("fallback", "Title"), rows.map { it.title })
    }

    @Test
    fun bellFollowsSubscriptionState() {
        val states = listOf(
            Triple(NotificationMode.DISABLED, R.drawable.ic_channel_bell_off, R.string.notification_mode_disabled),
            Triple(NotificationMode.ENABLED, R.drawable.ic_channel_bell_ringing, R.string.notification_mode_all_uploads),
            Triple(NotificationMode.KEYWORDS_ONLY, R.drawable.ic_channel_bell_filtered, R.string.notification_mode_keywords_only)
        )
        for (theme in listOf(R.style.BlackTheme, R.style.DarkTheme, R.style.LightTheme)) {
            val bell = ImageButton(ContextThemeWrapper(context, theme))
            ChannelNotificationBell.bind(bell, null)
            assertEquals(View.GONE, bell.visibility)
            for ((mode, icon, label) in states + states.first()) {
                ChannelNotificationBell.bind(bell, SubscriptionEntity(notificationMode = mode))
                assertEquals(View.VISIBLE, bell.visibility)
                assertEquals(icon, Shadows.shadowOf(bell.drawable).createdFromResId)
                assertEquals(1f, bell.alpha, 0f)
                assertEquals(context.getString(R.string.channel_notification_state, context.getString(label)), bell.contentDescription)
            }
            ChannelNotificationBell.bind(bell, null)
            assertEquals(View.GONE, bell.visibility)
        }
    }

    @Test
    fun bulkChangesPreserveKeywordsAndRespectBothSelectionAndProfile() {
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = database.subscriptionDAO()
            fun add(profile: String, url: String) = dao.insert(
                SubscriptionEntity(profileId = profile, serviceId = 0, url = url, name = url, notificationKeywords = "news")
            )
            val owner = org.schabi.newpipe.profiles.ProfileManager.DEFAULT_PROFILE_ID
            val selected = add(owner, "first")
            add(owner, "second")
            val foreign = add("b", "first")
            val missing = dao.insert(SubscriptionEntity(profileId = owner, serviceId = 0, url = null))
            val blank = add(owner, " ")
            val ids = setOf(selected, foreign, missing, blank)
            fun peerId() = org.schabi.newpipe.sync.DeviceIdentity(
                io.libp2p.core.crypto.generateKeyPair(io.libp2p.core.crypto.KeyType.ED25519).first
            ).peerId.toBase58()
            val store = org.schabi.newpipe.sync.RoomSubscriptionSyncStore(database, peerId())
            org.schabi.newpipe.local.subscription.changeNotificationModes(database, owner, ids, NotificationMode.ENABLED) {
                assertEquals(listOf(selected), it.map { row -> row.uid })
                assertEquals(true, database.inTransaction())
                store.recordLocalUpserts(it)
            }
            assertEquals("first", store.getPendingChanges(peerId(), org.schabi.newpipe.sync.MAX_SUBSCRIPTION_CHANGES_PER_BATCH).changes.single().url)
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                org.schabi.newpipe.local.subscription.changeNotificationModes(database, owner, ids, NotificationMode.DISABLED) {
                    error("Journal failed")
                }
            }
            val channels = dao.getAllDirectForProfile(owner)
            assertEquals(NotificationMode.ENABLED, channels.single { it.uid == selected }.notificationMode)
            assertEquals("news", channels.single { it.uid == selected }.notificationKeywords)
            assertEquals(true, channels.filter { it.uid != selected }.all { it.notificationMode == NotificationMode.DISABLED })
            assertEquals(NotificationMode.DISABLED, dao.getAllDirectForProfile("b").single().notificationMode)
        } finally {
            database.close()
        }
    }
}
