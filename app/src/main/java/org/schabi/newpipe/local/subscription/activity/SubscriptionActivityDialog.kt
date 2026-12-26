/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription.activity

import android.content.Context
import android.content.DialogInterface
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.DateFormat
import java.util.Date
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.dao.SubscriptionActivity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.databinding.DialogSubscriptionActivityBinding
import org.schabi.newpipe.util.ServiceHelper

internal object SubscriptionActivityDialog {
    private val presets = listOf(30, 90, 180, 365)
    private val details = mapOf(
        ActivityQuality.UNKNOWN to R.string.subscriptions_activity_unknown,
        ActivityQuality.STALE to R.string.subscriptions_activity_stale,
        ActivityQuality.UNAVAILABLE to R.string.subscriptions_activity_unavailable,
        ActivityQuality.FAILED to R.string.subscriptions_activity_failed
    )

    fun create(
        context: Context,
        rows: List<SubscriptionActivity>,
        filter: SubscriptionActivityFilter,
        confirm: (List<SubscriptionEntity>) -> Unit
    ): AlertDialog {
        val binding = DialogSubscriptionActivityBinding.inflate(LayoutInflater.from(context))
        val list = binding.activityChannels
        val custom = presets.size + 1
        val options = listOf(context.getString(R.string.subscriptions_activity_all)) +
            presets.map { context.getString(R.string.subscriptions_activity_days, it) } +
            context.getString(R.string.subscriptions_activity_custom) + details.values.map { context.getString(it) }
        val format = DateFormat.getDateInstance(DateFormat.MEDIUM)
        val services = rows.map { it.channel.serviceId }.distinct().associateWith(ServiceHelper::getNameOfServiceById)
        fun label(row: SubscriptionActivity): String {
            val channel = row.channel
            val title = context.getString(R.string.subscription_bulk_channel, channel.name ?: channel.url.orEmpty(), services[channel.serviceId])
            val date = row.latest?.let {
                val formatted = format.format(Date(it))
                if (it == row.latestApproximate) context.getString(R.string.subscriptions_activity_approximate, formatted) else formatted
            }
            val status = details[filter.quality(row)]?.let { context.getString(it) }
            return title + "\n" + listOfNotNull(date, status).joinToString(" · ")
        }
        var visible = emptyList<SubscriptionActivity>()
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.subscriptions_activity_title)
            .setView(binding.root)
            .setNeutralButton(R.string.subscription_select_all, null)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.unsubscribe) { _, _ ->
                confirm(visible.filterIndexed { index, _ -> list.isItemChecked(index) }.map { it.channel })
            }
            .create()

        fun updateCount() {
            val count = list.checkedItemCount
            binding.activityCount.text = context.getString(R.string.subscriptions_activity_count, visible.size, count)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled = count > 0
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).apply {
                isEnabled = visible.isNotEmpty()
                setText(if (count > 0 && count == visible.size) R.string.subscription_clear_selection else R.string.subscription_select_all)
            }
        }
        fun updateResults() {
            val position = binding.activityFilter.selectedItemPosition
            binding.activityDays.isVisible = position == custom
            val days = if (position == custom) {
                binding.activityDays.text.toString().toIntOrNull()?.takeIf { it > 0 }
            } else {
                presets.getOrNull(position - 1)
            }
            visible = if (position == custom && days == null) {
                emptyList()
            } else {
                filter.results(rows, binding.activityOrder.selectedItemPosition == 1, days, details.keys.elementAtOrNull(position - custom - 1))
            }
            list.clearChoices()
            // Format rows on demand. A large profile can have thousands of subscriptions.
            val snapshot = visible
            val labels = object : AbstractList<String>() {
                override val size = snapshot.size
                override fun get(index: Int) = label(snapshot[index])
            }
            list.adapter = ArrayAdapter(context, android.R.layout.simple_list_item_multiple_choice, labels)
            updateCount()
        }
        dialog.setOnShowListener {
            binding.activityOrder.options(
                listOf(context.getString(R.string.subscriptions_activity_newest), context.getString(R.string.subscriptions_activity_oldest)),
                ::updateResults
            )
            binding.activityFilter.options(options, ::updateResults)
            binding.activityDays.doAfterTextChanged { updateResults() }
            list.setOnItemClickListener { _, _, _, _ -> updateCount() }
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                val select = list.checkedItemCount != visible.size
                visible.indices.forEach { list.setItemChecked(it, select) }
                updateCount()
            }
            updateResults()
        }
        return dialog
    }

    private fun Spinner.options(labels: List<String>, update: () -> Unit) {
        adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, labels).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = update()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }
}
