/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.services.bandcamp.BandcampTagProvider
import org.schabi.newpipe.extractor.services.bilibili.BilibiliTagProvider
import org.schabi.newpipe.extractor.services.bitchute.BitchuteTagProvider
import org.schabi.newpipe.extractor.services.media_ccc.MediaCCCTagProvider
import org.schabi.newpipe.extractor.services.niconico.NiconicoTagProvider
import org.schabi.newpipe.extractor.services.odysee.OdyseeTagProvider
import org.schabi.newpipe.extractor.services.peertube.PeertubeTagProvider
import org.schabi.newpipe.extractor.services.soundcloud.SoundcloudTagProvider
import org.schabi.newpipe.extractor.services.vimeo.VimeoPublicApi
import org.schabi.newpipe.extractor.services.vimeo.VimeoTagProvider
import org.schabi.newpipe.extractor.services.youtube.YoutubeTagProvider
import org.schabi.newpipe.extractor.services.youtube.invidious.InvidiousBackend

/** Only registered built-in service objects may acquire a host-owned adapter. */
internal object BuiltInTagProviders {
    fun owns(service: StreamingService): Boolean = service === ServiceList.Bandcamp ||
        service === ServiceList.PeerTube || service === ServiceList.Odysee ||
        service === ServiceList.NicoNico || service === ServiceList.BitChute ||
        service === ServiceList.SoundCloud || service === ServiceList.MediaCCC || service === ServiceList.BiliBili ||
        (service === ServiceList.Vimeo && VimeoPublicApi.isConfigured()) ||
        (service === ServiceList.YouTube && !InvidiousBackend.isEnabled())

    fun isLookupOnly(serviceId: Int?): Boolean = serviceId == ServiceList.YouTube.serviceId ||
        serviceId == ServiceList.Vimeo.serviceId || serviceId == ServiceList.MediaCCC.serviceId ||
        serviceId == ServiceList.BiliBili.serviceId

    fun forService(service: StreamingService): TagCatalogProvider? = when {
        service === ServiceList.Bandcamp -> BandcampTagProvider()
        service === ServiceList.BiliBili -> BilibiliTagProvider()
        service === ServiceList.PeerTube -> PeertubeTagProvider(service)
        service === ServiceList.Odysee -> OdyseeTagProvider(service.serviceId)
        service === ServiceList.NicoNico -> NiconicoTagProvider()
        service === ServiceList.BitChute -> BitchuteTagProvider()
        service === ServiceList.SoundCloud -> SoundcloudTagProvider()
        service === ServiceList.YouTube && !InvidiousBackend.isEnabled() -> YoutubeTagProvider(service.serviceId)
        service === ServiceList.Vimeo && VimeoPublicApi.isConfigured() -> VimeoTagProvider(service.serviceId)
        service === ServiceList.MediaCCC -> MediaCCCTagProvider(service.serviceId)
        else -> null
    }
}
