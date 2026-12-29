/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.services.youtube.YoutubeService
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.profiles.ProfileManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginTagCollectionTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val profile = ProfileManager.getActiveProfileId(app)
    private val playback = app.getString(R.string.show_age_restricted_content)

    @Test
    fun canonicalLinksRequireAnExactPluginOriginAndVideoIdentifier() {
        val ph = TagScope(profile, 1000, "plugin:org.wizestream.plugin.pornhub", "https://www.pornhub.com")
        val video = "https://www.pornhub.com/view_video.php?viewkey=ph123"
        assertTrue(ph.safePage(video, "ph123"))
        assertFalse(ph.safePage(video, "ph456"))
        assertFalse(ph.safePage("$video&token=extra", "ph123"))
        assertFalse(ph.safePage("$video#fragment", "ph123"))
        assertFalse(ph.safePage(video.replace("www.", "user@www."), "ph123"))
        assertFalse(ph.copy(serviceKey = "plugin:org.example.other").safePage(video, "ph123"))
        assertFalse(ph.copy(instanceKey = "https://example.org").safePage(video, "ph123"))
        val xv = TagScope(profile, 1001, "plugin:org.wizestream.plugin.xvideos", "https://www.xvideos.com")
        assertTrue(xv.safePage("https://www.xvideos.com/video123/_", "123"))
        assertTrue(xv.safePage("https://www.xvideos.com/video.abc/_", "abc"))
        assertFalse(xv.safePage("https://www.xvideos.com/video123/_?extra=true", "123"))
    }

    @Test
    fun pluginDetailsAreIndexedOnlyWithConsentAndPublicAccess() {
        checkCollection("pornhub", "ph123", "/view_video.php?viewkey=ph123")
        checkCollection("xvideos", "abc", "/video.abc/_")
        checkCollection("sample", "abc", "/video/abc", restricted = false)
    }

    private fun checkCollection(provider: String, id: String, path: String, restricted: Boolean = true) {
        val pluginId = "org.wizestream.plugin.$provider"
        val serviceId = PluginInstallPolicy.serviceId(pluginId)
        val origin = "https://www.$provider.com"
        val url = origin + path
        val service = object : YoutubeService(serviceId) {
            override fun getServiceInfo() = ServiceInfo(provider, emptyList())
            override fun getBaseUrl() = origin
            override fun getStreamLHFactory() = object : LinkHandlerFactory() {
                override fun getUrl(contentId: String) = url
                override fun getId(value: String) = id
                override fun onAcceptUrl(value: String) = value == url
            }
        }
        val manifest = PluginManifest.parse(
            """{"pluginId":"$pluginId","name":"$provider","versionCode":1,"versionName":"1","apiVersion":"1.0","author":"Fixture","entryClass":"$pluginId.Plugin"}"""
        )
        val installed = app.getSharedPreferences("plugins", Context.MODE_PRIVATE)
        val pluginProfile = PluginManager::class.java.getDeclaredField("loadedProfileId").apply { isAccessible = true }
        val before = pluginProfile.get(null)

        @Suppress("UNCHECKED_CAST")
        val loaded = PluginManager::class.java.getDeclaredField("loaded").apply { isAccessible = true }.get(null) as MutableMap<Int, PluginManifest>
        ServiceList.register(service)
        try {
            pluginProfile.set(null, profile)
            loaded[serviceId] = manifest
            installed.edit().putString(
                "installed",
                """[{"pluginId":"$pluginId","name":"$provider","versionCode":1,"versionName":"1","fileName":"$pluginId-1.ppp","publicKey":"fixture","repositoryUrl":"https://example.org","sha256":"fixture","signature":"fixture"}]"""
            ).commit()
            prefs.edit().putBoolean(app.getString(R.string.plugins_enabled_key), true).commit()
            assertTrue(TagCollector.setEnabled(app, profile, true))
            if (restricted) {
                assertNull(TagCollector.capture(app, serviceId))
                assertTrue(PluginNsfwPreferences.confirmAdult(app, profile))
                assertNull(TagCollector.capture(app, serviceId))
                prefs.edit().putBoolean(playback, true).commit()
            }
            val admission = requireNotNull(TagCollector.capture(app, serviceId))
            val scope = admission.scope
            val info = StreamInfo(serviceId, url, url, StreamType.VIDEO_STREAM, id, "Fixture", 18)
            info.setPrivacy(StreamExtractor.Privacy.PUBLIC)
            info.setTags(listOf("Example", "example"))
            fun collect() = runBlocking(Dispatchers.IO) {
                TagCollector.remember(app, admission, info)
                TagIndexDatabase.get(app).observations().readPage(profile, scope.serviceKey, scope.instanceKey, "", null, 20)
            }
            if (!restricted) {
                assertTrue(collect().isEmpty())
                info.setAgeLimit(0)
            }
            info.setRequiresMembership(true)
            assertTrue(collect().isEmpty())
            info.setRequiresMembership(false)
            info.setPrivacy(StreamExtractor.Privacy.PRIVATE)
            assertTrue(collect().isEmpty())
            info.setPrivacy(StreamExtractor.Privacy.PUBLIC)
            assertEquals("example", collect().single().tagKey)
            info.setTags(listOf("Hidden"))
            if (restricted) {
                prefs.edit().putBoolean(playback, false).commit()
                assertFalse(scope.isCurrent(app))
                assertEquals(1, collect().size)
                prefs.edit().putBoolean(playback, true).commit()
                PluginNsfwPreferences.hide(app)
                assertFalse(scope.isCurrent(app))
                assertNull(TagCollector.capture(app, serviceId))
                assertEquals(1, collect().size)
            } else {
                assertNotNull(TagCollector.capture(app, serviceId))
                IncognitoMode.setEnabled(app, true)
                assertNull(TagCollector.capture(app, serviceId))
                assertEquals(1, collect().size)
                IncognitoMode.setEnabled(app, false)
                // The old extractor callback must remain retired after returning to public.
                assertEquals("example", collect().single().tagKey)
                assertNotNull(TagCollector.capture(app, serviceId))
            }
        } finally {
            ServiceList.unregister(serviceId)
            loaded.remove(serviceId)
            pluginProfile.set(null, before)
            installed.edit().remove("installed").commit()
            prefs.edit().remove(playback).commit()
            PluginNsfwPreferences.hide(app)
            IncognitoMode.setEnabled(app, false)
        }
    }
}
