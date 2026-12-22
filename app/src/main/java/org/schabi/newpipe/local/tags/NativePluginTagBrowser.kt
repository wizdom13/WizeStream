/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagOptionsPage
import org.schabi.newpipe.extractor.plugin.TagOptionsRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper

/** Provider-only discovery; results remain owned by the current view, scope and session. */
internal class NativePluginTagBrowser private constructor(
    private val fragment: Fragment,
    private val context: Context,
    private val scope: TagScope,
    private val service: StreamingService,
    private val manifest: PluginManifest?,
    private val privacyTicket: Long,
    val queryContext: TagQueryContext,
    provider: TagCatalogProvider
) : AutoCloseable {
    @Volatile private var closed = false
    private val session = NativeTagSession(provider, scope.serviceId, ::current)
    private var job: Job? = null

    fun current(): Boolean = !closed && runCatching {
        IncognitoMode.isPublicSessionCurrent(context, privacyTicket) &&
            scope.isCurrent(context) &&
            providerOwnerCurrent() &&
            NewPipe.getService(scope.serviceId) === service &&
            ServiceHelper.getSelectedServiceId(context) == scope.serviceId &&
            NewPipe.getPreferredLocalization() == queryContext.localization &&
            NewPipe.getPreferredContentCountry() == queryContext.contentCountry
    }.getOrDefault(false)

    private fun providerOwnerCurrent(): Boolean {
        val installed = manifest
        return if (installed == null) {
            BuiltInTagProviders.owns(service)
        } else {
            PluginManager.loadedProfileId == scope.profileId &&
                PluginManager.getLoadedManifest(scope.serviceId) === installed
        }
    }

    data class CatalogResult(val capabilities: TagCapabilities, val page: TagPage?)
    data class ContentResult(val rows: List<NativeTagNavigation.Row>, val related: List<TagCatalogEntry>, val next: String?)

    fun catalog(request: TagBrowseRequest, cursor: String?, present: (CatalogResult) -> Unit, failed: () -> Unit): Boolean = load(
        {
            val (capabilities, page) = session.catalogWithCapabilities(request, cursor)
            CatalogResult(capabilities, page)
        },
        present,
        failed
    )

    fun content(request: TagContentRequest, cursor: String?, present: (ContentResult) -> Unit, failed: () -> Unit): Boolean = load(
        {
            val page = session.content(request, cursor)
            ContentResult(NativeTagNavigation.rows(service, page.items), page.relatedTags, page.nextCursor)
        },
        present,
        failed
    )

    fun options(request: TagOptionsRequest, cursor: String?, present: (TagOptionsPage) -> Unit, failed: () -> Unit): Boolean = load(
        { session.options(request, cursor) },
        present,
        failed
    )

    fun navigate(row: NativeTagNavigation.Row) {
        if (!current() || !fragment.isAdded) return
        val manager = fragment.requireActivity().supportFragmentManager
        if (manager.isStateSaved) return
        when (row.type) {
            InfoItem.InfoType.STREAM -> NavigationHelper.openVideoDetailFragment(
                fragment.requireContext(),
                manager,
                scope.serviceId,
                row.url,
                row.title,
                null,
                false
            )

            InfoItem.InfoType.PLAYLIST -> NavigationHelper.openPlaylistFragment(manager, scope.serviceId, row.url, row.title)

            InfoItem.InfoType.CHANNEL -> NavigationHelper.openChannelFragment(manager, scope.serviceId, row.url, row.title)

            else -> Unit
        }
    }

    private fun <T> load(action: () -> T, present: (T) -> Unit, failed: () -> Unit): Boolean {
        if (!current() || job?.isActive == true || fragment.view == null) return false
        job = fragment.viewLifecycleOwner.lifecycleScope.launch {
            val value = try {
                runInterruptible(Dispatchers.IO) { action() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                job = null
                if (!closed && fragment.view != null) failed()
                return@launch
            }
            job = null
            if (!closed && fragment.view != null) {
                if (current()) present(value) else failed()
            }
        }
        return true
    }

    override fun close() {
        closed = true
        session.retire()
        job?.cancel()
        job = null
    }

    companion object {
        private fun plugin(scope: TagScope) = PluginManager.getLoadedManifest(scope.serviceId)?.takeIf {
            it.host == WizeStreamPluginApi.HOST && WizeStreamPluginApi.TAG_CATALOG in it.requiredCapabilities &&
                PluginManager.loadedProfileId == scope.profileId
        }

        fun available(scope: TagScope): Boolean {
            val service = runCatching { NewPipe.getService(scope.serviceId) }.getOrNull() ?: return false
            return BuiltInTagProviders.owns(service) || service is TagCatalogProvider && plugin(scope) != null
        }

        fun create(fragment: Fragment, scope: TagScope): NativePluginTagBrowser? {
            val context = fragment.requireContext().applicationContext
            if (!scope.isCurrent(context)) return null
            val service = runCatching { NewPipe.getService(scope.serviceId) }.getOrNull() ?: return null
            val builtIn = BuiltInTagProviders.forService(service)
            val manifest: PluginManifest?
            val provider: TagCatalogProvider
            if (builtIn != null) {
                manifest = null
                provider = builtIn
            } else {
                manifest = plugin(scope) ?: return null
                provider = service as? TagCatalogProvider ?: return null
            }
            val ticket = IncognitoMode.capturePublicSession(context)
            if (ticket < 0) return null
            val locale = TagQueryContext(NewPipe.getPreferredLocalization(), NewPipe.getPreferredContentCountry())
            return NativePluginTagBrowser(fragment, context, scope, service, manifest, ticket, locale, provider)
        }
    }
}

/** Detach only validated navigation data; never retain a provider-owned mutable InfoItem on the UI. */
internal object NativeTagNavigation {
    data class Row(val type: InfoItem.InfoType, val title: String, val url: String)

    fun rows(service: StreamingService, items: List<InfoItem>): List<Row> = items.mapNotNull { item ->
        if (item.serviceId != service.serviceId) return@mapNotNull null
        val type = item.infoType
        val title = item.name?.take(512)?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return@mapNotNull null
        val url = item.url?.takeIf(::safeUrl) ?: return@mapNotNull null
        val factory = when (type) {
            InfoItem.InfoType.STREAM -> service.streamLHFactory
            InfoItem.InfoType.PLAYLIST -> service.playlistLHFactory
            InfoItem.InfoType.CHANNEL -> service.channelLHFactory
            else -> null
        } ?: return@mapNotNull null
        val canonical = runCatching { factory.fromUrl(url).url }.getOrNull()?.takeIf(::safeUrl) ?: return@mapNotNull null
        Row(type, title, canonical)
    }.distinctBy { it.type to it.url }

    private fun safeUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        value.length <= 2048 && value.none(Char::isISOControl) &&
            uri.scheme == "https" && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawFragment == null
    }.getOrDefault(false)
}
