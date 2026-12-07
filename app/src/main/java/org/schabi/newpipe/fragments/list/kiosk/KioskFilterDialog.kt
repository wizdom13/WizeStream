/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.list.kiosk

import android.content.Context
import android.text.InputFilter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.SerialDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.KioskFilterGroup
import org.schabi.newpipe.extractor.plugin.KioskFilterLimits
import org.schabi.newpipe.extractor.plugin.KioskFilterOption

/** Material dialog with a bounded option page. No search text or draft is saved in view state. */
internal class KioskFilterDialog(
    private val context: Context,
    private val scope: KioskFilterScope,
    initial: Map<String, List<String>>,
    initialRemembered: Boolean,
    private val onApply: (Map<String, List<String>>, Boolean) -> Unit
) {
    private val draft = KioskFilterDraft(initial, initialRemembered)
    private val work = SerialDisposable()
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val inset = (24 * resources.displayMetrics.density).toInt()
        setPadding(inset, inset / 2, inset, inset / 2)
    }
    private val dialog: AlertDialog = MaterialAlertDialogBuilder(context)
        .setTitle(R.string.kiosk_filters)
        .setView(ScrollView(context).apply { addView(content) })
        .setPositiveButton(R.string.search_filter_apply, null)
        .setNegativeButton(R.string.cancel, null)
        .setNeutralButton(R.string.reset, null)
        .create()
    private var closed = false
    private var generation = 0L

    fun show() {
        dialog.setOnDismissListener {
            closed = true
            generation++
            work.dispose()
        }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { apply() }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            draft.clearAll()
            draft.remember = false
            groups()
        }
        groups()
    }

    fun isShowing(): Boolean = dialog.isShowing

    fun dismiss() {
        dialog.dismiss()
        work.dispose()
        closed = true
    }

    private fun groups() {
        content.removeAllViews()
        buttons(apply = false, reset = true)
        busy()
        val snapshot = draft.snapshot()
        load({ scope.session(snapshot).groups() }, { groups ->
            content.removeAllViews()
            buttons(apply = true, reset = true)
            if (scope.canRemember()) {
                val remember = MaterialCheckBox(context).apply {
                    setText(R.string.kiosk_filter_remember)
                    isChecked = draft.remember
                    isSaveEnabled = false
                    setOnCheckedChangeListener { _, checked -> draft.remember = checked }
                }
                content.addView(remember)
                label(context.getString(R.string.kiosk_filter_remember_help))
            }
            if (groups.isEmpty()) label(context.getString(R.string.kiosk_filter_no_options))
            for (group in groups) {
                button(context.getString(R.string.kiosk_filter_group_count, group.label, draft.count(group.id))) {
                    options(group, group.options, "", null)
                }
            }
        }, ::groupError)
    }

    private fun options(group: KioskFilterGroup, values: List<KioskFilterOption>, query: String, cursor: String?) {
        content.removeAllViews()
        buttons(apply = false, reset = false)
        label(group.label)
        button(context.getString(R.string.back)) { groups() }
        button(context.getString(R.string.clear)) {
            draft.clear(group.id)
            options(group, values, query, cursor)
        }
        if (group.searchable) {
            val field = EditText(context).apply {
                isSingleLine = true
                filters = arrayOf(InputFilter.LengthFilter(KioskFilterLimits.MAX_QUERY_LENGTH))
                hint = context.getString(R.string.kiosk_filter_search_options)
                setText(query)
                isSaveEnabled = false
            }
            content.addView(field)
            button(context.getString(R.string.search)) {
                search(group, field.text.toString(), null)
            }
        }
        if (values.isEmpty()) label(context.getString(R.string.kiosk_filter_no_options))
        val checkboxes = linkedMapOf<String, MaterialCheckBox>()
        for (option in values) {
            val choice = MaterialCheckBox(context).apply {
                text = option.label
                isChecked = draft.isSelected(group.id, option.id)
            }
            checkboxes[option.id] = choice
            content.addView(choice)
            choice.setOnClickListener {
                if (!draft.toggle(group, option.id)) {
                    Toast.makeText(context, R.string.kiosk_filter_selection_limit, Toast.LENGTH_SHORT).show()
                }
                for ((id, checkbox) in checkboxes) checkbox.isChecked = draft.isSelected(group.id, id)
            }
        }
        if (cursor != null) {
            button(context.getString(R.string.kiosk_filter_more_options)) {
                search(group, query, cursor)
            }
        }
    }

    private fun search(group: KioskFilterGroup, query: String, cursor: String?) {
        content.removeAllViews()
        busy()
        button(context.getString(R.string.back)) { groups() }
        val snapshot = draft.snapshot()
        load({ scope.session(snapshot).searchOptions(group.id, query, cursor) }, { page ->
            options(group, page.options, query, page.nextCursor)
        }, {
            options(group, emptyList(), query, null)
            label(context.getString(R.string.kiosk_filter_load_failed))
        })
    }

    private fun apply() {
        buttons(apply = false, reset = false)
        val snapshot = draft.snapshot()
        val action = draft.rememberAction(scope.canRemember())
        val remembered = action == KioskRememberAction.SAVE
        content.removeAllViews()
        busy()
        load({
            val session = scope.session(snapshot)
            if (snapshot.isNotEmpty()) {
                session.validateSelection()
            } else {
                session.groups()
            }
            check(scope.persistRemembered(action, snapshot))
        }, {
            if (!scope.isCurrent()) {
                dismiss()
            } else {
                dismiss()
                onApply(snapshot, remembered)
            }
        }, ::groupError)
    }

    private fun groupError() {
        content.removeAllViews()
        label(context.getString(R.string.kiosk_filter_load_failed))
        button(context.getString(R.string.kiosk_filter_retry)) { groups() }
        buttons(apply = false, reset = true)
    }

    private fun <T : Any> load(operation: () -> T, success: (T) -> Unit, failure: () -> Unit) {
        val token = ++generation
        work.set(
            Single.fromCallable { operation() }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ result ->
                    if (!closed && token == generation) {
                        if (scope.isCurrent()) success(result) else dismiss()
                    }
                }, {
                    if (!closed && token == generation) {
                        if (scope.isCurrent()) failure() else dismiss()
                    }
                })
        )
    }

    private fun buttons(apply: Boolean, reset: Boolean) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = apply
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = reset
    }

    private fun busy() {
        content.addView(ProgressBar(context))
    }

    private fun label(value: String) {
        content.addView(TextView(context).apply { text = value })
    }

    private fun button(value: String, click: () -> Unit) {
        content.addView(
            MaterialButton(context).apply {
                text = value
                isAllCaps = false
                setOnClickListener { click() }
            }
        )
    }
}
