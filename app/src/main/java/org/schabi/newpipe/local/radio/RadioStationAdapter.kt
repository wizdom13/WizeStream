package org.schabi.newpipe.local.radio

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.error
import coil3.request.placeholder
import coil3.request.target
import java.io.File
import org.schabi.newpipe.R
import org.schabi.newpipe.local.stations.StationCheckResult
import org.schabi.newpipe.local.stations.label
import org.schabi.newpipe.util.image.CoilHelper

internal class RadioStationAdapter(
    private val play: (RadioStation) -> Unit,
    private val showActions: (RadioStation) -> Unit
) : ListAdapter<RadioStation, RadioStationAdapter.Holder>(StationDiff) {
    private var artwork: Map<String, File> = emptyMap()
    private var savedUrls: Set<String> = emptySet()
    private var availability: Map<String, StationCheckResult> = emptyMap()

    fun updateAvailability(results: Map<String, StationCheckResult>) {
        if (availability == results) return
        availability = results
        if (itemCount > 0) notifyItemRangeChanged(0, itemCount)
    }

    fun updateSavedUrls(urls: Set<String>) {
        if (urls == savedUrls) return
        val changed = (savedUrls - urls) + (urls - savedUrls)
        savedUrls = urls.toSet()
        currentList.forEachIndexed { index, station ->
            if (station.url in changed) notifyItemChanged(index)
        }
    }

    fun updateArtwork(files: Map<String, File>) {
        artwork = files
        // The same file path can contain a replacement image; refresh currently bound rows.
        if (itemCount > 0) notifyItemRangeChanged(0, itemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_radio_station, parent, false)
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val station = getItem(position)
        holder.title.text = station.name
        val details = RadioStationDetails.label(station, holder.itemView.context::getString)
        holder.details.text = listOfNotNull(details, availability[station.url]?.label(holder.itemView.context))
            .filter { it.isNotBlank() }.joinToString(" · ")
        holder.details.isVisible = true
        holder.saved.isVisible = station.url in savedUrls
        val local = artwork[station.url]
        if (local == null) {
            CoilHelper.loadRadioLogo(holder.logo, station.logoUrl)
        } else {
            val context = holder.logo.context
            context.imageLoader.enqueue(
                ImageRequest.Builder(context)
                    .data(local)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .placeholder(R.drawable.ic_radio)
                    .error(R.drawable.ic_radio)
                    .target(holder.logo)
                    .build()
            )
        }
        holder.actions.contentDescription = holder.itemView.context.getString(R.string.radio_station_actions, station.name)
        holder.actions.setOnClickListener { showActions(station) }
        holder.itemView.setOnClickListener { play(station) }
        holder.itemView.setOnLongClickListener {
            showActions(station)
            true
        }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val logo: ImageView = view.findViewById(R.id.radio_station_logo)
        val title: TextView = view.findViewById(R.id.radio_station_title)
        val details: TextView = view.findViewById(R.id.radio_station_details)
        val saved: TextView = view.findViewById(R.id.radio_station_saved_status)
        val actions: View = view.findViewById(R.id.radio_station_actions)
    }

    private object StationDiff : DiffUtil.ItemCallback<RadioStation>() {
        override fun areItemsTheSame(oldItem: RadioStation, newItem: RadioStation): Boolean = oldItem.url == newItem.url

        override fun areContentsTheSame(oldItem: RadioStation, newItem: RadioStation): Boolean = oldItem == newItem
    }
}
