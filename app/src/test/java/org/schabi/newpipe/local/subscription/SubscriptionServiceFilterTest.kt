/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.subscription

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.plugin.PluginContractTest
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SubscriptionServiceFilterTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val pluginState get() = context.getSharedPreferences("plugins", Context.MODE_PRIVATE)
    private val preferences get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val registeredIds = mutableSetOf<Int>()

    @Before
    fun setup() {
        pluginState.edit().clear().commit()
        preferences.edit().clear().commit()
    }

    @After
    fun cleanup() {
        registeredIds.forEach(ServiceList::unregister)
        pluginState.edit().clear().commit()
        PluginManager.getInstalled(context)
        preferences.edit().clear().commit()
    }

    @Test
    fun allKeepsEverySavedChannelAndSpecificServicesUseIdentityInsteadOfPosition() {
        val channels = listOf(
            channel(0),
            channel(10),
            channel(1_234_567),
            channel(2_000_000_001),
            channel(-2)
        )
        assertEquals(channels, channels.filter { SubscriptionServiceFilter.matches(SubscriptionServiceFilter.ALL_SERVICES, it) })
        assertEquals(channels, channels.filter(SubscriptionServiceFilter.scope(SubscriptionServiceFilter.ALL_SERVICES)::includes))
        assertEquals(listOf(channels[3]), channels.filter { SubscriptionServiceFilter.matches(2_000_000_001, it) })
        assertEquals(listOf(channels[3]), channels.filter(SubscriptionServiceFilter.scope(2_000_000_001)::includes))
        assertFalse(SubscriptionServiceFilter.matches(3, channels[3]))
    }

    @Test
    fun youtubeServiceIncludesRegularMusicAndCombinedSubscriptions() {
        val youtube = listOf(
            channel(0, SubscriptionEntity.YOUTUBE_MODE_REGULAR),
            channel(0, SubscriptionEntity.YOUTUBE_MODE_MUSIC),
            channel(0, SubscriptionEntity.YOUTUBE_MODE_ALL)
        )
        val channels = youtube + channel(1)
        assertEquals(youtube, channels.filter { SubscriptionServiceFilter.matches(0, it) })
        assertEquals(youtube, channels.filter(SubscriptionServiceFilter.scope(0)::includes))
    }

    @Test
    fun optionsAlwaysStartWithAllAndContainOnlyDistinctSavedServicesInStableLabelOrder() {
        val all = SubscriptionServiceFilter.Option(
            SubscriptionServiceFilter.ALL_SERVICES,
            context.getString(R.string.subscription_service_all)
        )
        assertEquals(listOf(all), SubscriptionServiceFilter.options(context, emptyList()))
        val ids = listOf(10, 0, 1, 10, SubscriptionServiceFilter.ALL_SERVICES, 0)
        val expected = listOf(
            all,
            SubscriptionServiceFilter.Option(1, "SoundCloud"),
            SubscriptionServiceFilter.Option(10, "Vimeo"),
            SubscriptionServiceFilter.Option(0, "YouTube")
        )
        assertEquals(expected, SubscriptionServiceFilter.options(context, ids))
        assertEquals(expected, SubscriptionServiceFilter.options(context, ids.reversed()))
    }

    @Test
    fun registeredProviderNameTakesPriorityAndKnownServicesDoNotReadPluginReceipts() {
        val pluginId = "org.example.subscriptionfilter.registered"
        val id = PluginInstallPolicy.serviceId(pluginId)
        saveReceipt(pluginId, "Receipt alias")
        ServiceList.register(PluginContractTest.NamedService(id, "Fixture provider"))
        registeredIds.add(id)
        var receiptReads = 0
        val guarded = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                if (name == "plugins") receiptReads++
                return super.getSharedPreferences(name, mode)
            }
        }
        assertEquals("Fixture provider", SubscriptionServiceFilter.name(guarded, id))
        assertEquals("YouTube", SubscriptionServiceFilter.name(guarded, 0))
        assertEquals(context.getString(R.string.subscription_service_all), SubscriptionServiceFilter.name(guarded, SubscriptionServiceFilter.ALL_SERVICES))
        assertEquals(
            listOf(SubscriptionServiceFilter.ALL_SERVICES, id, 10),
            SubscriptionServiceFilter.options(guarded, listOf(10, id, id)).map { it.serviceId }
        )
        assertEquals(0, receiptReads)
    }

    @Test
    fun disabledPluginUsesReceiptNameWithoutLoadingCodeOrChangingTheBrowsingService() {
        val pluginId = "org.example.subscriptionfilter.fixture"
        val id = PluginInstallPolicy.serviceId(pluginId)
        saveReceipt(pluginId, "Saved fixture")
        preferences.edit()
            .putBoolean(context.getString(R.string.plugins_enabled_key), false)
            .putString(context.getString(R.string.current_service_key), "PeerTube")
            .commit()
        val originalPreferences = preferences.all.toMap()
        val originalReceipt = pluginState.getString("installed", null)
        assertNull(ServiceList.getById(id))
        assertFalse(PluginManager.isLoaded(pluginId))

        assertEquals("Saved fixture", SubscriptionServiceFilter.name(context, id))
        assertTrue(SubscriptionServiceFilter.options(context, listOf(id, 0)).contains(SubscriptionServiceFilter.Option(id, "Saved fixture")))
        assertEquals(originalPreferences, preferences.all)
        assertEquals(originalReceipt, pluginState.getString("installed", null))
        assertNull(ServiceList.getById(id))
        assertFalse(PluginManager.isLoaded(pluginId))

        pluginState.edit().remove("installed").commit()
        assertEquals(unavailable(id), SubscriptionServiceFilter.name(context, id))
        assertEquals(id, SubscriptionServiceFilter.options(context, listOf(id)).last().serviceId)
    }

    @Test
    fun unknownIdsAndUnreadableReceiptsKeepDistinctSelectableFallbacks() {
        val ids = listOf(1_234_567, 2_345_678)
        pluginState.edit().putString("installed", "not valid JSON").commit()
        val options = SubscriptionServiceFilter.options(context, ids)
        assertEquals(ids.toSet(), options.drop(1).map { it.serviceId }.toSet())
        assertEquals(ids.map(::unavailable).toSet(), options.drop(1).map { it.label }.toSet())
        assertEquals(unavailable(999), SubscriptionServiceFilter.name(context, 999))
    }

    private fun channel(serviceId: Int, mode: Int = SubscriptionEntity.YOUTUBE_MODE_REGULAR) = SubscriptionEntity(serviceId = serviceId, youtubeModeMask = mode)

    private fun unavailable(id: Int) = context.getString(R.string.subscription_service_unavailable, id)

    private fun saveReceipt(pluginId: String, name: String) {
        val receipt = JsonObject().apply {
            put("pluginId", pluginId)
            put("name", name)
            put("versionCode", 1)
            put("versionName", "1.0.0")
            put("publicKey", "fixture-key")
            put("repositoryUrl", "https://example.invalid/index.json")
            put("fileName", "$pluginId-1-fixture.ppp")
            put("sha256", "0".repeat(64))
            put("signature", "fixture-signature")
        }
        val receipts = JsonArray().apply { add(receipt) }
        pluginState.edit().putString("installed", JsonWriter.string(receipts)).commit()
    }
}
