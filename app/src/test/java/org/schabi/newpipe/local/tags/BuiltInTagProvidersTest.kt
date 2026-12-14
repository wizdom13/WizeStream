/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.services.bandcamp.BandcampService
import org.schabi.newpipe.extractor.services.vimeo.VimeoPublicApi
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

class BuiltInTagProvidersTest {
    @Test
    fun adaptersDeclareIndependentCatalogAndContentCapabilities() {
        val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)
        val bandcamp = requireNotNull(BuiltInTagProviders.forService(ServiceList.Bandcamp)).getTagCapabilities(context)
        assertTrue(bandcamp.supportsCatalog)
        assertFalse(bandcamp.supportsTagContent)
        val peertube = requireNotNull(BuiltInTagProviders.forService(ServiceList.PeerTube)).getTagCapabilities(context)
        assertFalse(peertube.supportsCatalog)
        assertTrue(peertube.supportsTagContent)
        val odysee = requireNotNull(BuiltInTagProviders.forService(ServiceList.Odysee)).getTagCapabilities(context)
        assertTrue(odysee.supportsCatalog)
        assertTrue(odysee.supportsTagContent)
        assertFalse(odysee.supportsRelatedTags)
        val niconico = requireNotNull(BuiltInTagProviders.forService(ServiceList.NicoNico)).getTagCapabilities(context)
        assertTrue(niconico.supportsCatalog)
        assertFalse(niconico.supportsTagContent)
        assertFalse(niconico.supportsRelatedTags)
        val bitchute = requireNotNull(BuiltInTagProviders.forService(ServiceList.BitChute)).getTagCapabilities(context)
        assertTrue(bitchute.supportsCatalog)
        assertFalse(bitchute.supportsTagContent)
        assertFalse(bitchute.supportsRelatedTags)
        val soundcloud = requireNotNull(BuiltInTagProviders.forService(ServiceList.SoundCloud)).getTagCapabilities(context)
        assertTrue(soundcloud.supportsCatalog)
        assertFalse(soundcloud.supportsTagContent)
        assertFalse(soundcloud.supportsRelatedTags)
        if (!InvidiousBackend.isEnabled()) {
            val youtube = requireNotNull(BuiltInTagProviders.forService(ServiceList.YouTube)).getTagCapabilities(context)
            assertTrue(youtube.supportsCatalog)
            assertTrue(youtube.supportsTagContent)
            assertFalse(youtube.supportsRelatedTags)
        } else {
            assertNull(BuiltInTagProviders.forService(ServiceList.YouTube))
        }
    }

    @Test
    fun exactLookupProvidersAndUnsupportedProvidersRemainDistinct() {
        val context = TagQueryContext(Localization.DEFAULT, ContentCountry.DEFAULT)
        val media = requireNotNull(BuiltInTagProviders.forService(ServiceList.MediaCCC)).getTagCapabilities(context)
        assertTrue(media.supportsCatalog)
        assertTrue(media.supportsTagContent)
        assertTrue(BuiltInTagProviders.isLookupOnly(ServiceList.MediaCCC.serviceId))
        assertTrue(BuiltInTagProviders.isLookupOnly(ServiceList.Vimeo.serviceId))
        if (VimeoPublicApi.isConfigured()) {
            val vimeo = requireNotNull(BuiltInTagProviders.forService(ServiceList.Vimeo)).getTagCapabilities(context)
            assertTrue(vimeo.supportsTagContent)
        } else {
            assertNull(BuiltInTagProviders.forService(ServiceList.Vimeo))
        }
        val bilibili = requireNotNull(BuiltInTagProviders.forService(ServiceList.BiliBili)).getTagCapabilities(context)
        assertTrue(bilibili.supportsCatalog)
        assertFalse(bilibili.supportsTagContent)
        assertFalse(bilibili.supportsRelatedTags)
        assertTrue(BuiltInTagProviders.isLookupOnly(ServiceList.BiliBili.serviceId))
        assertNull(BuiltInTagProviders.forService(ServiceList.Rumble))
        assertNull(BuiltInTagProviders.forService(ServiceList.Podcasts))
    }

    @Test
    fun builtInIdentityIsNotAnIdOrDisplayNameMatch() {
        val copy = BandcampService(ServiceList.Bandcamp.serviceId)
        assertFalse(BuiltInTagProviders.owns(copy))
        assertNull(BuiltInTagProviders.forService(copy))
        ServiceList.builtIn().filterNot(BuiltInTagProviders::owns).forEach {
            assertNull(BuiltInTagProviders.forService(it))
        }
    }
}
