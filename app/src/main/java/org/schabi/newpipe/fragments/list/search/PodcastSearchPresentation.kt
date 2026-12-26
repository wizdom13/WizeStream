/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.search

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.View
import android.widget.TextView
import androidx.fragment.app.FragmentManager
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentSearchBinding
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.subscription.PodcastUrlDialog

/** Discovery is explicit and separate from the library's local filtering. */
object PodcastSearchPresentation {
    private val URL_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    @JvmStatic
    fun configure(fragment: SearchFragment, binding: FragmentSearchBinding) {
        bindNotice(binding.podcastSearchNotice, fragment.serviceId)
        val showSearch = fragment.serviceId == ServiceList.Podcasts.serviceId
        binding.searchDownloadedOnly.visibility = if (showSearch) View.GONE else View.VISIBLE
        if (showSearch) {
            fragment.loadedTypes = ""
            fragment.downloadedOnly = false
            fragment.durationOrder = SearchResultOrdering.SERVICE_ORDER
            fragment.minimumDuration = 0
            fragment.maximumDuration = 0
        }
    }

    @JvmStatic
    fun bindNotice(view: TextView, serviceId: Int) {
        view.visibility = if (serviceId == ServiceList.Podcasts.serviceId) View.VISIBLE else View.GONE
        if (view.visibility != View.VISIBLE) return
        val context = view.context
        view.text = SpannableStringBuilder()
            .append(context.getString(R.string.podcast_search_attribution), URLSpan("https://podcastindex.org/"), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            .append(" · ")
            .append(context.getString(R.string.podcast_search_privacy), URLSpan("https://github.com/Podcastindex-org/legal/blob/main/PrivacyPolicy.md"), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            .append('\n')
            .append(context.getString(R.string.podcast_search_disclosure))
        view.movementMethod = LinkMovementMethod.getInstance()
    }

    /** A pasted feed, including a rejected private/credential URL, is never a directory query. */
    @JvmStatic
    fun openFeedLinkIfRequested(manager: FragmentManager, serviceId: Int, query: String): Boolean {
        if (serviceId != ServiceList.Podcasts.serviceId || !URL_PREFIX.containsMatchIn(query)) return false
        PodcastUrlDialog.showDialog(manager, initialUrl = query)
        return true
    }
}
