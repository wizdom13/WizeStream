package org.schabi.newpipe.local.tv

import android.view.LayoutInflater
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import java.util.Locale
import org.schabi.newpipe.R

internal class TvDirectoryPicker(private val inflater: LayoutInflater, private val track: (AlertDialog) -> Unit) {
    private val context = inflater.context

    fun show(previous: TvDirectorySelection?, onSelect: (TvDirectorySelection) -> Unit) {
        var source = previous?.source ?: TvDirectorySource.IPTV_ORG
        val sources = TvDirectorySource.entries
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.tv_directory_source)
            .setSingleChoiceItems(sources.map { it.title }.toTypedArray(), sources.indexOf(source)) { _, index -> source = sources[index] }
            .setPositiveButton(R.string.tv_directory_continue) { _, _ ->
                val sameSource = previous?.takeIf { it.source == source }
                if (source == TvDirectorySource.IPTV_ORG) {
                    scope(source, sameSource, onSelect)
                } else {
                    areas(source, TvDirectoryScope.COUNTRY, sameSource, onSelect)
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
        track(dialog)
    }

    private fun scope(source: TvDirectorySource, previous: TvDirectorySelection?, onSelect: (TvDirectorySelection) -> Unit) {
        val scopes = TvDirectoryScope.entries
        var selected = previous?.area?.scope ?: TvDirectoryScope.COUNTRY
        val labels = intArrayOf(R.string.tv_directory_countries, R.string.tv_directory_regions, R.string.tv_directory_international)
        val dialog = MaterialAlertDialogBuilder(context).setTitle(R.string.tv_directory_scope)
            .setSingleChoiceItems(labels.map(context::getString).toTypedArray(), scopes.indexOf(selected)) { _, index -> selected = scopes[index] }
            .setPositiveButton(R.string.tv_directory_continue) { _, _ ->
                if (selected == TvDirectoryScope.INTERNATIONAL) {
                    onSelect(TvDirectorySelection(source, TvDirectoryInternational, TvDirectoryInternational.label(context)))
                } else {
                    areas(source, selected, previous?.takeIf { it.area.scope == selected }, onSelect)
                }
            }
            .setNegativeButton(R.string.cancel, null).show()
        track(dialog)
    }

    private fun areas(source: TvDirectorySource, scope: TvDirectoryScope, previous: TvDirectorySelection?, onSelect: (TvDirectorySelection) -> Unit) {
        val content = inflater.inflate(R.layout.dialog_radio_filter_picker, null)
        val input = content.findViewById<EditText>(R.id.radio_dialog_edit)
        content.findViewById<TextInputLayout>(R.id.radio_filter_search).setHint(R.string.search)
        content.findViewById<TextView>(R.id.radio_filter_status).apply {
            text = context.getString(R.string.tv_directory_notice) + if (scope == TvDirectoryScope.REGION) {
                "\n\n" + context.getString(R.string.tv_directory_region_notice)
            } else {
                ""
            }
            isVisible = true
        }
        val list = content.findViewById<ListView>(R.id.radio_filter_choices)
        val adapter = ArrayAdapter<String>(context, android.R.layout.simple_list_item_single_choice)
        val choices = TvDirectory.choices(context, source, scope)
        val selected = previous?.area?.code ?: if (scope == TvDirectoryScope.COUNTRY) Locale.getDefault().country else "WW"
        var visible = choices
        list.adapter = adapter
        fun render() {
            val text = input.text.toString().trim()
            visible = choices.filter { it.label(context).contains(text, true) || it.name.contains(text, true) || it.code.contains(text, true) }
            adapter.setNotifyOnChange(false)
            adapter.clear()
            adapter.addAll(visible.map { "${it.label(context)} (${it.code})" })
            adapter.notifyDataSetChanged()
            list.clearChoices()
            val position = visible.indexOfFirst { it.code == selected }
            if (position >= 0) list.setItemChecked(position, true)
        }
        val title = if (scope == TvDirectoryScope.COUNTRY) R.string.tv_directory_country else R.string.tv_directory_region
        val dialog = MaterialAlertDialogBuilder(context).setTitle(context.getString(title, source.title))
            .setView(content).setNegativeButton(R.string.cancel, null).show()
        track(dialog)
        input.doAfterTextChanged { render() }
        list.setOnItemClickListener { _, _, position, _ ->
            val area = visible[position]
            onSelect(TvDirectorySelection(source, area, area.label(context)))
            dialog.dismiss()
        }
        render()
        val position = visible.indexOfFirst { it.code == selected }
        if (position >= 0) list.setSelection(position)
    }
}
