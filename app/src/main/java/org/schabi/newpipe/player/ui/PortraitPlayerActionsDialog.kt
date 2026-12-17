package org.schabi.newpipe.player.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R

/** Drag-and-drop editor that saves only stable action keys, not fragile view positions. */
object PortraitPlayerActionsDialog {
    @JvmStatic
    fun show(context: Context) = showEditor(context, false)

    @JvmStatic
    fun showUnified(context: Context) = showEditor(context, true)

    private fun showEditor(context: Context, unified: Boolean) {
        val builder = MaterialAlertDialogBuilder(context)
        val themed = builder.context
        val order = PortraitPlayerActions.keys(context).toMutableList()
        val hidden = if (unified) UnifiedPlayerActions.hidden(context).toMutableSet() else null
        fun visible(keys: List<String>) = keys.filterNot { it in hidden.orEmpty() }
        val preview = PortraitActionPreview(themed, visible(order))
        val adapter = ActionAdapter(themed, order) { preview.update(visible(it)) }
        adapter.hidden = hidden
        val scale = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * scale + 0.5f).toInt()
        val hint = TextView(themed).apply {
            setText(if (unified) R.string.unified_player_actions_hint else R.string.portrait_player_actions_drag_hint)
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val list = RecyclerView(themed).apply {
            id = R.id.player_action_order_list
            layoutManager = LinearLayoutManager(themed)
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (context.resources.displayMetrics.heightPixels * 0.55f).toInt()
            )
        }
        attachDrag(list, adapter)

        val content = LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            addView(preview.view)
            addView(hint)
            addView(list)
        }
        builder
            .setTitle(if (unified) R.string.unified_player_actions_title else R.string.portrait_player_actions_title)
            .setView(content)
            .setPositiveButton(R.string.portrait_player_actions_save) { _, _ ->
                if (hidden != null) {
                    UnifiedPlayerActions.save(context, order, hidden)
                } else {
                    PortraitPlayerActions.save(context, order)
                }
            }
            .setNeutralButton(R.string.portrait_player_actions_reset) { _, _ ->
                if (unified) {
                    UnifiedPlayerActions.save(context, PortraitPlayerActions.normalize(null), UnifiedPlayerActions.chapterKeys)
                } else {
                    PortraitPlayerActions.reset(context)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    internal fun attachDrag(list: RecyclerView, adapter: ActionAdapter) {
        val drag = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                source: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                return adapter.move(source.bindingAdapterPosition, target.bindingAdapterPosition)
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
        })
        drag.attachToRecyclerView(list)
        adapter.startDrag = drag::startDrag
    }

    internal class ActionAdapter(
        private val context: Context,
        private val keys: MutableList<String>,
        private val onMoved: (List<String>) -> Unit
    ) : RecyclerView.Adapter<ActionAdapter.Holder>() {
        var canHide: (String) -> Boolean = UnifiedPlayerActions::canHide
        var startDrag: (RecyclerView.ViewHolder) -> Unit = {}
        var hidden: MutableSet<String>? = null

        @SuppressLint("ClickableViewAccessibility") // Each row also exposes accessible move actions.
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val holder = Holder(LayoutInflater.from(context).inflate(R.layout.player_action_order_item, parent, false))
            holder.handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    startDrag(holder)
                    true
                } else {
                    false
                }
            }
            ViewCompat.setAccessibilityDelegate(
                holder.itemView,
                object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        val position = holder.bindingAdapterPosition
                        if (position > 0) info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(R.id.player_action_move_up, context.getString(R.string.player_action_move_up)))
                        if (position in 0 until keys.lastIndex) info.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat(R.id.player_action_move_down, context.getString(R.string.player_action_move_down)))
                    }

                    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean = when (action) {
                        R.id.player_action_move_up -> move(holder.bindingAdapterPosition, holder.bindingAdapterPosition - 1)
                        R.id.player_action_move_down -> move(holder.bindingAdapterPosition, holder.bindingAdapterPosition + 1)
                        else -> super.performAccessibilityAction(host, action, args)
                    }
                }
            )
            return holder
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val key = keys[position]
            val label = PortraitPlayerActions.label(context, key)
            holder.label.text = label
            holder.icon.setImageResource(PlayerActionIcons.drawableId(key))
            holder.itemView.contentDescription = label
            holder.toggle.setOnCheckedChangeListener(null)
            val draft = hidden
            holder.toggle.visibility = if (draft != null && canHide(key)) View.VISIBLE else View.GONE
            holder.toggle.contentDescription = label
            holder.toggle.isChecked = key !in draft.orEmpty()
            holder.toggle.setOnCheckedChangeListener { _, checked ->
                if (draft != null && canHide(key)) {
                    if (checked) draft.remove(key) else draft.add(key)
                    onMoved(keys)
                }
            }
        }

        override fun getItemCount(): Int = keys.size

        fun move(from: Int, to: Int): Boolean {
            if (from !in keys.indices || to !in keys.indices || from == to) return false
            keys.add(to, keys.removeAt(from))
            notifyItemMoved(from, to)
            onMoved(keys)
            return true
        }

        class Holder(row: View) : RecyclerView.ViewHolder(row) {
            val icon: ImageView = row.findViewById(R.id.player_action_icon)
            val label: TextView = row.findViewById(R.id.player_action_label)
            val handle: View = row.findViewById(R.id.player_action_drag_handle)
            val toggle: CheckBox = row.findViewById(R.id.player_action_visibility_toggle)
        }
    }
}

/** Read-only miniature action strip. Reordering never touches playback controls or preferences. */
internal class PortraitActionPreview(
    context: Context,
    initial: List<String>
) {
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    val view = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = true
        addView(row)
        contentDescription = context.getString(R.string.portrait_actions_preview_title)
    }

    init {
        update(initial)
    }

    fun update(keys: List<String>) {
        row.removeAllViews()
        PortraitActionPreviewModel.visible(keys).forEach { key ->
            val label = TextView(row.context).apply {
                text = PortraitPlayerActions.label(context, key)
                val inset = (10 * resources.displayMetrics.density).toInt()
                setPadding(inset, inset, inset, inset)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            }
            row.addView(label)
        }
    }
}

internal object PortraitActionPreviewModel {
    private const val MAX_PREVIEW_ACTIONS = 8

    fun visible(keys: List<String>): List<String> = keys.take(MAX_PREVIEW_ACTIONS)
}
