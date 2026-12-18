package org.schabi.newpipe.player.ui

import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.tabs.TabLayout
import org.schabi.newpipe.R

internal object PlayerLayoutSheet {
    fun show(activity: Context, initial: PlayerLayoutDraft, applyLayout: (PlayerLayoutDraft, Boolean) -> Unit): BottomSheetDialog {
        val sheet = BottomSheetDialog(activity)
        val context = sheet.context
        var draft = initial
        val padding = (12 * context.resources.displayMetrics.density).toInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val tabs = TabLayout(context).apply {
            tabMode = TabLayout.MODE_SCROLLABLE
            addTab(newTab().setText(R.string.player_layout_top))
            addTab(newTab().setText(R.string.player_layout_more))
            addTab(newTab().setText(R.string.player_layout_bottom))
        }
        content.addView(tabs)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun render(page: Int) {
            body.removeAllViews()
            if (page == 2) {
                val options = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(padding, 0, padding, 0)
                }
                for ((key, label) in PlayerLayoutOptions.bottom) {
                    val check = MaterialCheckBox(context).apply {
                        setText(label)
                        isChecked = key !in draft.hidden
                        setOnCheckedChangeListener { _, checked ->
                            if (checked) draft.hidden.remove(key) else draft.hidden.add(key)
                        }
                    }
                    options.addView(check)
                }
                val hint = TextView(context).apply { setText(R.string.player_layout_exit) }
                options.addView(hint)
                body.addView(ScrollView(context).apply { addView(options) })
                return
            }
            val order = if (page == 0) draft.top else draft.menuOrder()
            fun visible() = order.filterNot(draft.hidden::contains)
            val preview = PortraitActionPreview(context, visible())
            body.addView(preview.view)
            val adapter = PortraitPlayerActionsDialog.ActionAdapter(context, order) {
                if (page == 1) {
                    draft.updateMenu(order)
                }
                preview.update(visible())
            }
            adapter.canHide = { it in PlayerLayoutOptions.top || UnifiedPlayerActions.canHide(it) }
            adapter.hidden = draft.hidden
            val list = RecyclerView(context).apply {
                layoutManager = LinearLayoutManager(context)
                this.adapter = adapter
            }
            PortraitPlayerActionsDialog.attachDrag(list, adapter)
            body.addView(list)
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = render(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        render(0)
        val footer = LinearLayout(context).apply { setPadding(padding, 0, padding, padding) }
        fun action(label: Int, click: () -> Unit) {
            val button = MaterialButton(context).apply {
                setText(label)
                setPaddingRelative(padding / 2, padding / 2, padding / 2, padding / 2)
                setOnClickListener { click() }
            }
            footer.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        action(R.string.reset) {
            draft = PlayerLayoutDraft.defaults()
            render(tabs.selectedTabPosition)
        }
        action(R.string.player_layout_session_only) {
            applyLayout(draft, true)
            sheet.dismiss()
        }
        action(R.string.save) {
            applyLayout(draft, false)
            sheet.dismiss()
        }
        content.addView(footer)
        val height = (activity.resources.displayMetrics.heightPixels * 0.8f).toInt()
        sheet.setContentView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
        return sheet
    }
}
