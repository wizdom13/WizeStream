/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.tags

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import org.schabi.newpipe.R
import org.schabi.newpipe.util.ServiceHelper

/** Home destination foundation; the catalog reader and collection controls arrive separately. */
class TagsHomeFragment : Fragment() {
    private var serviceTitle: TextView? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = inflater.context
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            serviceTitle = TextView(context).also { addView(it) }
            addView(TextView(context).apply { setText(R.string.tags_home_pending) })
        }
    }

    override fun onResume() {
        super.onResume()
        serviceTitle?.text = getString(R.string.tags_home_service, ServiceHelper.getSelectedServiceName(requireContext()))
    }

    override fun onDestroyView() {
        serviceTitle = null
        super.onDestroyView()
    }
}
