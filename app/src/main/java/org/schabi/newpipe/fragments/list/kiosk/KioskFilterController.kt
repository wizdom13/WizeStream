/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.content.Context
import io.reactivex.rxjava3.core.Single
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.ListInfo
import org.schabi.newpipe.extractor.Page

/** View-owned filter selection and worker sessions. Never persist provider results or cursors. */
internal class KioskFilterController(
    context: Context,
    private val serviceId: Int,
    private val kioskId: String,
    private val onChanged: Runnable
) {
    private val app = context.applicationContext
    private var editor: KioskFilterDialog? = null
    private var scope: KioskFilterScope? = null
    private var selections: Map<String, List<String>> = emptyMap()
    private var session: KioskFilteredBrowseSession? = null

    fun isAvailable(): Boolean = KioskFilterScope.capture(app, serviceId, kioskId) != null

    fun hasFilters(): Boolean = selections.isNotEmpty()

    fun isAuthorized(): Boolean = !hasFilters() || scope?.isCurrent() == true

    fun canPublish(): Boolean = !hasFilters() || session?.isCurrent() == true

    fun show(context: Context) {
        val owner = KioskFilterScope.capture(app, serviceId, kioskId) ?: return
        editor?.dismiss()
        val initial = selections.takeIf { isAuthorized() }.orEmpty()
        editor = KioskFilterDialog(context, owner, initial) { applied ->
            if (owner.isCurrent()) {
                retire()
                selections = applied
                scope = owner.takeIf { applied.isNotEmpty() }
                onChanged.run()
            }
        }.also { it.show() }
    }

    fun firstPage(): Single<ListInfo<InfoItem>>? {
        if (!hasFilters()) return null
        val owner = scope ?: return Single.error(failure())
        retire()
        val next = owner.session(selections)
        session = next
        return Single.fromCallable<ListInfo<InfoItem>> {
            next.firstPage().also { check(it.errors.isEmpty()) }
        }.onErrorResumeNext { Single.error(failure()) }
    }

    fun more(page: Page?): Single<InfoItemsPage<InfoItem>>? {
        if (!hasFilters()) return null
        val active = session ?: return Single.error(failure())
        return Single.fromCallable {
            active.more(requireNotNull(page)).also { check(it.errors.isEmpty()) }
        }.onErrorResumeNext { Single.error(failure()) }
    }

    fun pause(): Boolean {
        editor?.dismiss()
        editor = null
        retire()
        return hasFilters()
    }

    fun retire() {
        session?.retire()
        session = null
    }

    // Do not propagate provider query/option values into persisted diagnostic bundles.
    private fun failure() = IllegalStateException("Filtered kiosk request unavailable")
}
