/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.local.subscription

import android.content.Context
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.LibraryServiceScope
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.util.ServiceHelper

/** Follow navigation by default while keeping explicit choices independent of plugin availability. */
internal object SubscriptionServiceFilter {
    const val FOLLOW_SELECTED = LibraryServiceScope.FOLLOW_SELECTED
    const val ALL_SERVICES = FeedScope.ALL_SERVICES

    data class Option(val serviceId: Int, val label: String)

    fun scope(context: Context, selection: Int): FeedScope = LibraryServiceScope.resolve(context, selection)

    /** Use all of the profile's saved service IDs, before applying search or this filter. */
    fun options(context: Context, serviceIds: List<Int>): List<Option> {
        // A missing plugin can still have a receipt when disabled or unable to load. Read it once
        // only if an unregistered plugin ID needs a label; never load code to display saved data.
        val receiptNames by lazy(LazyThreadSafetyMode.NONE) { installedNames(context) }
        val services = serviceIds.distinct().filter { it != ALL_SERVICES && it != FOLLOW_SELECTED }.map { serviceId ->
            Option(serviceId, resolveName(context, serviceId) { receiptNames })
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Option::label).thenBy(Option::serviceId))
        return listOf(
            Option(FOLLOW_SELECTED, name(context, FOLLOW_SELECTED)),
            Option(ALL_SERVICES, context.getString(R.string.subscription_service_all))
        ) + services
    }

    fun name(context: Context, serviceId: Int): String = resolveName(context, serviceId) { installedNames(context) }

    private fun resolveName(
        context: Context,
        serviceId: Int,
        installedNames: () -> Map<Int, String>
    ): String {
        if (serviceId == FOLLOW_SELECTED) {
            return context.getString(R.string.library_service_selected_name, ServiceHelper.getSelectedServiceName(context))
        }
        if (serviceId == ALL_SERVICES) return context.getString(R.string.subscription_service_all)
        ServiceList.getById(serviceId)?.serviceInfo?.name?.takeIf(String::isNotBlank)?.let { return it }
        if (serviceId >= ServiceList.FIRST_DYNAMIC_PLUGIN_ID) {
            installedNames()[serviceId]?.takeIf(String::isNotBlank)?.let { return it }
        }
        return context.getString(R.string.subscription_service_unavailable, serviceId)
    }

    private fun installedNames(context: Context): Map<Int, String> = PluginManager.getInstalled(context).associate { PluginInstallPolicy.serviceId(it.pluginId) to it.name }
}
