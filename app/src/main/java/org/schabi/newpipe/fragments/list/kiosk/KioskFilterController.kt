/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.content.Context
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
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
    private val sessions = KioskRefreshSessions<KioskFilteredBrowseSession>(
        KioskFilteredBrowseSession::isCurrent,
        KioskFilteredBrowseSession::retire
    )
    private var rememberedOwner: KioskFilterScope? = null
    private var remembered = false

    fun isAvailable(): Boolean = KioskFilterScope.capture(app, serviceId, kioskId) != null

    fun hasFilters(): Boolean = selections.isNotEmpty()

    fun isAuthorized(): Boolean = !hasFilters() || scope?.isCurrent() == true

    fun canPublish(): Boolean = !hasFilters() || sessions.active?.isCurrent() == true

    fun canAutoRefresh(): Boolean = editor?.isShowing() != true && isAuthorized() && canPublish()

    /** Fetch using a new session so the displayed continuation survives a failed refresh. */
    fun refreshPage(): Single<ListInfo<InfoItem>>? {
        if (!hasFilters()) return null
        val owner = scope ?: return Single.error(failure())
        if (!canAutoRefresh()) return Single.error(failure())
        val next = owner.session(selections)
        sessions.stage(next)
        return Single.fromCallable<ListInfo<InfoItem>> {
            next.firstPage().also { check(it.errors.isEmpty()) }
        }.onErrorResumeNext { Single.error(failure()) }
    }

    fun commitRefresh(): Boolean = sessions.commit()

    fun cancelRefresh() = sessions.cancel()

    fun show(context: Context) {
        val owner = KioskFilterScope.capture(app, serviceId, kioskId) ?: return
        editor?.dismiss()
        val initial = selections.takeIf { isAuthorized() }.orEmpty()
        val initialRemembered = remembered && rememberedOwner?.isCurrent() == true && owner.canRemember()
        editor = KioskFilterDialog(context, owner, initial, initialRemembered) { applied, remember ->
            if (owner.isCurrent()) {
                retire()
                selections = applied
                scope = owner.takeIf { applied.isNotEmpty() }
                rememberedOwner = owner
                remembered = remember
                onChanged.run()
            }
        }.also { it.show() }
    }

    fun firstPage(fallback: Single<ListInfo<InfoItem>>): Single<ListInfo<InfoItem>> {
        if (hasFilters() || rememberedOwner?.isCurrent() == true) return selectedPage(fallback)
        val owner = KioskFilterScope.capture(app, serviceId, kioskId) ?: return fallback
        if (!owner.canRemember()) return fallback
        // Restore before displaying a first page, on IO. Only the owning main-thread callback
        // can install a selection. The fragment disposes this request on pause or replacement.
        return Single.fromCallable { owner.readRemembered().orEmpty() }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .flatMap { saved ->
                if (!owner.isCurrent()) {
                    Single.error(failure())
                } else {
                    rememberedOwner = owner
                    remembered = saved.isNotEmpty()
                    selections = saved
                    scope = owner.takeIf { saved.isNotEmpty() }
                    selectedPage(fallback).subscribeOn(Schedulers.io())
                }
            }
    }

    private fun selectedPage(fallback: Single<ListInfo<InfoItem>>): Single<ListInfo<InfoItem>> {
        if (!hasFilters()) return fallback
        val owner = scope ?: return Single.error(failure())
        if (!owner.isCurrent()) return Single.error(failure())
        retire()
        val next = owner.session(selections)
        sessions.replace(next)
        return Single.fromCallable<ListInfo<InfoItem>> {
            next.firstPage().also { check(it.errors.isEmpty()) }
        }.onErrorResumeNext { Single.error(failure()) }
    }

    fun more(page: Page?): Single<InfoItemsPage<InfoItem>>? {
        if (!hasFilters()) return null
        val active = sessions.active ?: return Single.error(failure())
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
        sessions.clear()
    }

    // Do not propagate provider query/option values into persisted diagnostic bundles.
    private fun failure() = IllegalStateException("Filtered kiosk request unavailable")
}
