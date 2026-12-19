package org.schabi.newpipe.info_list.holder

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.schabi.newpipe.R

internal object SoundCloudGoActions {
    @JvmStatic
    fun explain(context: Context) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.soundcloud_go_plus_badge)
            .setMessage(R.string.soundcloud_go_plus_content)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
