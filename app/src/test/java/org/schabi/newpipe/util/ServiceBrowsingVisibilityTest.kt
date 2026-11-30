/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

import android.app.Application
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.view.Menu
import android.view.View
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DrawerHeaderBinding
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerService
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.SelectKioskFragment
import org.schabi.newpipe.settings.tabs.TabsManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp")
class ServiceBrowsingVisibilityTest {
    private lateinit var host: ActivityController<Host>
    private val activity get() = host.get()
    private lateinit var profileId: String
    private lateinit var menu: Menu
    private lateinit var tabs: TabsManager

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(Host::class.java).setup().visible()
        PreferenceManager.getDefaultSharedPreferences(activity).edit().clear().commit()
        KidsMode.lock()
        profileId = ProfileManager.getActiveProfileId(activity)
        ServiceHelper.setSelectedServiceId(activity, ServiceList.YouTube.serviceId)
        menu = PopupMenu(activity, View(activity)).menu
        tabs = TabsManager.getManager(activity)
    }

    @After
    fun tearDown() {
        tabs.unsetSavedTabsListener()
        host.pause().stop().destroy()
        KidsMode.lock()
    }

    @Test
    fun defaultDrawerContainsBothYoutubeModesAndEveryBuiltInProvider() {
        val peertube = ServiceDrawerMenu.populate(activity, menu, MUSIC_ITEM_ID)

        assertSame(menu.findItem(ServiceList.PeerTube.serviceId), peertube)
        assertEquals(ServiceList.builtIn().size + 1, menu.size())
        ServiceList.builtIn().forEach { service ->
            assertEquals(service.serviceInfo.name, menu.findItem(service.serviceId).title)
            assertNotNull(menu.findItem(service.serviceId).icon)
        }
        assertEquals(activity.getString(R.string.youtube_music), menu.findItem(MUSIC_ITEM_ID).title)
        assertTrue(menu.findItem(ServiceList.YouTube.serviceId).isChecked)
        assertFalse(menu.findItem(MUSIC_ITEM_ID).isChecked)
    }

    @Test
    fun musicOnlyFallbackUpdatesHomeSelectionAndMenuWithoutTouchingBoundPlayback() {
        var homeChanges = 0
        tabs.setSavedTabsListener { homeChanges++ }
        val holder = PlayerHolder.getInstance()
        val serviceField = PlayerHolder::class.java.getDeclaredField("playerService").apply { isAccessible = true }
        val previousService = serviceField.get(holder)
        val boundService = mock(PlayerService::class.java)
        val player = mock(Player::class.java)
        `when`(boundService.player).thenReturn(player)
        serviceField.set(holder, boundService)
        try {
            ServiceVisibility.getEntries(activity).filterNot { it.isYoutubeMusic }.forEach { hide(it.key) }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Home must receive the existing selected-service preference notification", homeChanges > 0)
            assertTrue(ServiceHelper.isYoutubeMusicMode(activity))
            assertEquals(
                ServiceHelper.YOUTUBE_MUSIC_MODE,
                PreferenceManager.getDefaultSharedPreferences(activity)
                    .getString(activity.getString(R.string.current_service_key), null)
            )
            assertEquals(listOf(ServiceList.YouTube), ServiceHelper.getVisibleServices(activity))

            // A new Context reads the persisted choice; repopulation drops previously visible rows.
            val restored = activity.createConfigurationContext(activity.resources.configuration)
            ServiceDrawerMenu.populate(restored, menu, MUSIC_ITEM_ID)
            assertEquals(1, menu.size())
            assertNull(menu.findItem(ServiceList.YouTube.serviceId))
            assertTrue(menu.findItem(MUSIC_ITEM_ID).isChecked)
            assertSame(ServiceList.YouTube, NewPipe.getServiceByUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
            assertSame(boundService, serviceField.get(holder))
            verifyNoInteractions(boundService, player)
        } finally {
            serviceField.set(holder, previousService)
        }
    }

    @Test
    fun musicCanBeHiddenIndependentlyAndShowingAllRefreshesExistingMenu() {
        ServiceHelper.setYoutubeMusicMode(activity)
        ServiceDrawerMenu.populate(activity, menu, MUSIC_ITEM_ID)
        assertTrue(menu.findItem(MUSIC_ITEM_ID).isChecked)

        hide(ServiceVisibility.YOUTUBE_MUSIC_KEY)
        ServiceDrawerMenu.populate(activity, menu, MUSIC_ITEM_ID)
        assertNull(menu.findItem(MUSIC_ITEM_ID))
        assertTrue(menu.findItem(ServiceList.YouTube.serviceId).isChecked)
        assertFalse(ServiceHelper.isYoutubeMusicMode(activity))

        assertEquals(ServiceVisibility.ChangeResult.APPLIED, ServiceVisibility.showAll(activity, profileId))
        ServiceDrawerMenu.populate(activity, menu, MUSIC_ITEM_ID)
        assertEquals(ServiceList.builtIn().size + 1, menu.size())
        assertNotNull(menu.findItem(MUSIC_ITEM_ID))
        assertTrue(menu.findItem(ServiceList.YouTube.serviceId).isChecked)
    }

    @Test
    fun kioskChooserDoesNotOfferOrdinaryYoutubeWhenOnlyItsMusicModeIsVisible() {
        assertTrue(kioskLabels().any { it.contains("YouTube") })
        hide(ServiceVisibility.keyForService(ServiceList.YouTube.serviceId))
        assertTrue(ServiceVisibility.isYoutubeMusicVisible(activity))
        assertTrue(ServiceHelper.getVisibleServices(activity).contains(ServiceList.YouTube))
        val remaining = kioskLabels()
        assertFalse(remaining.any { it.contains("YouTube") })
        assertTrue(remaining.any { it.contains("SoundCloud") })
    }

    @Test
    fun drawerManagementAndSelectorHaveSeparateAccessibleTouchTargets() {
        val header = DrawerHeaderBinding.inflate(activity.layoutInflater)
        activity.setContentView(header.root)
        header.root.measure(
            View.MeasureSpec.makeMeasureSpec(dp(304), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        header.root.layout(0, 0, header.root.measuredWidth, header.root.measuredHeight)
        val manage = header.drawerHeaderManageServices
        val select = header.drawerHeaderActionButton
        assertEquals(activity.getString(R.string.manage_services), manage.contentDescription)
        assertTrue(manage.isFocusable)
        assertEquals(dp(48), manage.width)
        assertEquals(dp(48), manage.height)
        assertTrue(select.height >= dp(48))
        val manageBounds = Rect()
        val selectBounds = Rect()
        assertTrue(manage.getGlobalVisibleRect(manageBounds))
        assertTrue(select.getGlobalVisibleRect(selectBounds))
        assertFalse(Rect.intersects(manageBounds, selectBounds))
    }

    private fun hide(key: String) {
        assertEquals(ServiceVisibility.ChangeResult.APPLIED, ServiceVisibility.setVisible(activity, profileId, key, false))
    }

    private fun kioskLabels(): List<String> {
        val picker = SelectKioskFragment()
        picker.showNow(activity.supportFragmentManager, "kiosks")
        try {
            val list = picker.requireView().findViewById<RecyclerView>(R.id.items_list)
            val adapter = requireNotNull(list.adapter)
            return (0 until adapter.itemCount).map { position ->
                @Suppress("UNCHECKED_CAST")
                val typed = adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
                val holder = typed.createViewHolder(list, typed.getItemViewType(position))
                typed.bindViewHolder(holder, position)
                holder.itemView.findViewById<TextView>(R.id.itemTitleView).text.toString()
            }
        } finally {
            picker.dismissNow()
        }
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    class Host : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.DarkTheme)
            super.onCreate(savedInstanceState)
        }
    }

    companion object {
        private const val MUSIC_ITEM_ID = -50
    }
}
