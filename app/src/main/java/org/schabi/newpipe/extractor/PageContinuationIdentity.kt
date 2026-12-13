/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor

/** Request-scoped value identity for a Page, including body-based continuation tokens. */
internal data class PageContinuationIdentity private constructor(
    val url: String?,
    val id: String?,
    val ids: List<String>?,
    val cookies: Map<String, String>?,
    val body: List<Byte>?
) {
    companion object {
        fun from(page: Page) = PageContinuationIdentity(
            page.url,
            page.id,
            page.ids?.toList(),
            page.cookies?.toMap(),
            page.body?.toList()
        )
    }
}
