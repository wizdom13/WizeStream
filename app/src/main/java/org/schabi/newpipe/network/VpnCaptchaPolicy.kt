/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import android.text.TextUtils
import android.webkit.WebView
import org.schabi.newpipe.R

/** WebView has an independent network stack, so it cannot opt into the managed socket lease. */
class VpnCaptchaPolicy(private val view: WebView) : AutoCloseable {
    private var url: String? = null
    private var previous: Boolean? = null
    private val observer = VpnNetworkPolicy.observe(::refresh)

    fun load(url: String) {
        this.url = url
        refresh()
    }

    private fun refresh() {
        val required = VpnNetworkPolicy.isRequired()
        VpnWebWorkers.update(required)
        view.settings.blockNetworkLoads = required
        if (previous == required) return
        previous = required
        if (required) {
            view.stopLoading()
            view.loadDataWithBaseURL(
                "about:blank",
                "<html><body><p>${TextUtils.htmlEncode(view.context.getString(R.string.require_vpn_captcha))}</p></body></html>",
                "text/html",
                "UTF-8",
                null
            )
        } else {
            url?.let(view::loadUrl)
        }
    }

    override fun close() = observer.close()
}
