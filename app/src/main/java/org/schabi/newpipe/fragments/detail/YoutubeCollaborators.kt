package org.schabi.newpipe.fragments.detail

import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.StaffInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.util.NavigationHelper

/** Only the structured YouTube owner dialog supplies channel identities here. */
internal object YoutubeCollaborators {
    private val channel = Regex("https://www[.]youtube[.]com/channel/UC[A-Za-z0-9_-]{22}")

    fun channels(service: Int, uploader: String?, staff: Collection<StaffInfoItem>?): List<StaffInfoItem> {
        if (service != ServiceList.YouTube.serviceId || uploader == null || !channel.matches(uploader)) return emptyList()
        return staff.orEmpty().filter {
            it.serviceId == service && it.url != uploader && channel.matches(it.url.orEmpty()) && !it.name.isNullOrBlank()
        }.distinctBy { it.url }
    }

    @JvmStatic
    fun addTo(layout: LinearLayout, fragment: Fragment, info: StreamInfo) {
        channels(info.serviceId, info.uploaderUrl, info.staffs).forEach { creator ->
            layout.addView(
                MaterialButton(layout.context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.youtube_collaborator_channel, creator.name.trim())
                    isAllCaps = false
                    setOnClickListener {
                        val manager = fragment.activity?.supportFragmentManager ?: return@setOnClickListener
                        if (!manager.isStateSaved) {
                            NavigationHelper.openChannelFragment(manager, creator.serviceId, creator.url, creator.name)
                        }
                    }
                }
            )
        }
    }
}
