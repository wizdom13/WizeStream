/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.util

/** Discovery listings change independently of a provider's stream metadata and media URLs. */
internal object PluginKioskCachePolicy {
    const val MAX_LIFETIME_MILLIS = 60_000L
}
