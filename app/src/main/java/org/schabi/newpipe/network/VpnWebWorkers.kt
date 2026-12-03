/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.network

import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature

/** Workers can outlive their CAPTCHA view; keep their network setting tied to the app policy. */
internal object VpnWebWorkers {
    private var configured = false

    fun update(required: Boolean) {
        // Do not initialize WebView on ordinary launches where this optional policy is off.
        if (!required && !configured) return
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BLOCK_NETWORK_LOADS)) {
                ServiceWorkerControllerCompat.getInstance().serviceWorkerWebSettings.blockNetworkLoads = required
                configured = true
            }
        }
    }
}
