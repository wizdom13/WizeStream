/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.content.Context
import android.text.InputFilter
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.TagBrowseRequest
import org.schabi.newpipe.extractor.plugin.TagCapabilities
import org.schabi.newpipe.extractor.plugin.TagCatalogEntry
import org.schabi.newpipe.extractor.plugin.TagCatalogProvider
import org.schabi.newpipe.extractor.plugin.TagCombination
import org.schabi.newpipe.extractor.plugin.TagContentRequest
import org.schabi.newpipe.extractor.plugin.TagPage
import org.schabi.newpipe.extractor.plugin.TagQueryContext
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ServiceHelper

/** Explicit provider browsing; no background collection, history writes or legacy fallback. */
internal class NativePluginTagBrowser private constructor(
    private val fragment: Fragment,
    private val context: Context,
    private val scope: TagScope,
    private val service: StreamingService,
    private val manifest: PluginManifest,
    private val privacyTicket: Long,
    private val queryContext: TagQueryContext,
    provider: TagCatalogProvider
) : AutoCloseable {
    @Volatile private var closed = false
    private val session = NativeTagSession(provider, scope.serviceId, ::current)
    private var job: Job? = null
    private var dialog: AlertDialog? = null
    private var generation = 0L

    private fun current(): Boolean = !closed && runCatching {
        IncognitoMode.isPublicSessionCurrent(context, privacyTicket) &&
            scope.isCurrent(context) &&
            PluginManager.loadedProfileId == scope.profileId &&
            PluginManager.getLoadedManifest(scope.serviceId) === manifest &&
            NewPipe.getService(scope.serviceId) === service &&
            ServiceHelper.getSelectedServiceId(context) == scope.serviceId &&
            NewPipe.getPreferredLocalization() == queryContext.localization &&
            NewPipe.getPreferredContentCountry() == queryContext.contentCountry
    }.getOrDefault(false)

    fun open() {
        if (!current() || job?.isActive == true || fragment.view == null) return
        dialog?.dismiss()
        val input = EditText(fragment.requireContext()).apply {
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(128))
            setHint(R.string.tags_provider_search)
        }
        dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.tags_provider_source)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.search) { _, _ ->
                val query = input.text.toString().trim()
                if (query.none(Char::isISOControl)) {
                    catalog(TagBrowseRequest(queryContext, query, emptyMap()), null)
                }
            }
            .show()
    }

    private fun catalog(request: TagBrowseRequest, cursor: String?) {
        load(
            {
                val capabilities = session.capabilities(request.context)
                CatalogResult(capabilities, if (capabilities.supportsCatalog) session.catalog(request, cursor) else null)
            }
        ) { result ->
            val page = result.page
            val builder = MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(R.string.tags_provider_source)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.tags_provider_search) { _, _ -> open() }
            if (page == null) {
                builder.setMessage(R.string.tags_provider_unavailable)
            } else {
                if (page.entries.isEmpty()) {
                    builder.setMessage(R.string.tags_provider_empty)
                } else {
                    builder.setItems(page.entries.map { it.label }.toTypedArray()) { _, index ->
                        if (current()) select(page.entries[index], result.capabilities)
                    }
                }
                page.nextCursor?.let { next ->
                    builder.setNeutralButton(R.string.tags_provider_next) { _, _ -> catalog(request, next) }
                }
            }
            dialog = builder.show()
        }
    }

    private fun select(tag: TagCatalogEntry, capabilities: TagCapabilities) {
        if (!capabilities.supportsTagContent) {
            dialog = MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(tag.label)
                .setMessage(R.string.tags_provider_no_content)
                .setPositiveButton(R.string.ok, null)
                .show()
            return
        }
        val combination = if (TagCombination.ALL in capabilities.combinations) TagCombination.ALL else TagCombination.ANY
        content(tag.label, TagContentRequest(queryContext, listOf(tag.id), combination, emptyList(), emptyMap()), null)
    }

    private fun content(title: String, request: TagContentRequest, cursor: String?) {
        load(
            {
                val page = session.content(request, cursor)
                ContentResult(NativeTagNavigation.rows(service, page.items), page.nextCursor)
            }
        ) { result ->
            val builder = MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(title)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.tags_provider_search) { _, _ -> open() }
            if (result.rows.isEmpty()) {
                builder.setMessage(R.string.tags_provider_empty)
            } else {
                builder.setItems(result.rows.map { it.title }.toTypedArray()) { _, index ->
                    if (current()) navigate(result.rows[index])
                }
            }
            result.next?.let { next ->
                builder.setNeutralButton(R.string.tags_provider_next) { _, _ -> content(title, request, next) }
            }
            dialog = builder.show()
        }
    }

    private fun navigate(row: NativeTagNavigation.Row) {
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

    private fun <T> load(action: () -> T, present: (T) -> Unit) {
        if (!current() || job?.isActive == true || fragment.view == null) return
        val ticket = ++generation
        dialog?.dismiss()
        val progress = MaterialAlertDialogBuilder(fragment.requireContext())
            .setMessage(R.string.tags_loading)
            .setNegativeButton(R.string.cancel) { _, _ -> job?.cancel() }
            .create()
        progress.setOnCancelListener { job?.cancel() }
        dialog = progress
        progress.show()
        job = fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                val value = runInterruptible(Dispatchers.IO) { action() }
                if (ticket == generation && current() && fragment.view != null) {
                    progress.dismiss()
                    present(value)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (ticket == generation && current() && fragment.view != null) {
                    progress.dismiss()
                    dialog = MaterialAlertDialogBuilder(fragment.requireContext())
                        .setMessage(R.string.tags_load_failed)
                        .setPositiveButton(R.string.ok, null)
                        .show()
                }
            } finally {
                progress.dismiss()
                if (ticket == generation) {
                    if (dialog === progress) dialog = null
                    job = null
                }
            }
        }
    }

    override fun close() {
        closed = true
        session.retire()
        generation++
        job?.cancel()
        job = null
        dialog?.dismiss()
        dialog = null
    }

    private data class CatalogResult(val capabilities: TagCapabilities, val page: TagPage?)
    private data class ContentResult(val rows: List<NativeTagNavigation.Row>, val next: String?)

    companion object {
        fun create(fragment: Fragment, scope: TagScope): NativePluginTagBrowser? {
            val context = fragment.requireContext().applicationContext
            val manifest = PluginManager.getLoadedManifest(scope.serviceId) ?: return null
            if (manifest.host != WizeStreamPluginApi.HOST ||
                WizeStreamPluginApi.TAG_CATALOG !in manifest.requiredCapabilities ||
                PluginManager.loadedProfileId != scope.profileId || !scope.isCurrent(context)
            ) {
                return null
            }
            val service = runCatching { NewPipe.getService(scope.serviceId) }.getOrNull() ?: return null
            val provider = service as? TagCatalogProvider ?: return null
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
