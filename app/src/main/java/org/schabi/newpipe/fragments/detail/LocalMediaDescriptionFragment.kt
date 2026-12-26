/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.os.BundleCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import java.text.DateFormat
import java.text.NumberFormat
import java.time.OffsetDateTime
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.download.DownloadPlayback
import org.schabi.newpipe.download.OfflinePlaybackMetadata
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata
import org.schabi.newpipe.local.comments.CommentArchive
import org.schabi.newpipe.local.comments.OfflineCommentSource
import org.schabi.newpipe.player.playqueue.PlayQueueItem
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.transcript.TranscriptDialog
import org.schabi.newpipe.util.Localization
import us.shandian.giga.get.FinishedMission

class LocalMediaDescriptionFragment : BaseDescriptionFragment() {
    private lateinit var item: PlayQueueItem
    private val metadataEditor = LocalMp3MetadataEditor(this) { item }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        item = requireNotNull(
            BundleCompat.getSerializable(
                requireArguments(),
                ARG_ITEM,
                PlayQueueItem::class.java
            )
        )
        metadataEditor.restore(savedInstanceState)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        metadataEditor.save(outState)
    }

    override fun onDestroyView() {
        metadataEditor.closeDialog()
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val inflater = LayoutInflater.from(requireContext())
        val appContext = requireContext().applicationContext
        val profileId = ProfileManager.getActiveProfileId(appContext)
        viewLifecycleOwner.lifecycleScope.launch {
            val (metadata, download, offline) = withContext(Dispatchers.IO) {
                val download = DownloadPlayback.find(appContext, item.url)
                Triple(LocalMediaMetadataReader.read(appContext, item), download, OfflinePlaybackMetadata.resolve(appContext, item.url, download))
            }
            val verifiedSource = offline.sourceInfo?.takeIf { offline.verifiedDownload }
            val displayedMetadata = LocalMediaSourceMetadata.withProviderFallback(metadata, verifiedSource)
            populateMetadata(inflater, displayedMetadata)
            metadataEditor.add(binding.detailMetadataLayout, displayedMetadata, offline.identity, profileId)
            if (!offline.staleDownload) {
                download?.let { showDownloadMetadata(it, offline.sourceInfo?.serviceId) }
                verifiedSource?.let { source ->
                    val music = ProviderMusicMetadata.forStream(source)
                    if (music != null && music.trackNumber > 0) {
                        addMetadataItem(inflater, binding.detailMetadataLayout, false, R.string.local_media_source_track_number, music.trackNumber.toString())
                    }
                    if (source.serviceId != ServiceList.Bandcamp.serviceId && source.serviceId != ServiceList.SoundCloud.serviceId) {
                        addMetadataItem(inflater, binding.detailMetadataLayout, false, R.string.metadata_category, source.category.orEmpty())
                    }
                    source.textualUploadDate?.takeIf { it.isNotBlank() }?.let { published ->
                        showPublishedDate(runCatching { Localization.formatDate(OffsetDateTime.parse(published)) }.getOrDefault(published))
                    }
                }
            }
            val comments = OfflineCommentSource.from(offline)
            if (comments != null && CommentArchive.isEnabled(appContext)) {
                binding.detailMetadataLayout.addView(
                    MaterialButton(requireContext()).apply {
                        setText(R.string.comment_archive_view)
                        setOnClickListener {
                            comments.show(context, viewLifecycleOwner, item.url) {
                                profileId == ProfileManager.getActiveProfileId(appContext)
                            }
                        }
                    }
                )
            }
            val localSidecars = withContext(Dispatchers.IO) {
                LocalSubtitleMetadata.localSidecars(appContext, item.url, offline.subtitles.map { it.content }.toSet())
            }
            showSubtitleMetadata(metadata.subtitleTracks + offline.subtitles.mapNotNull(LocalSubtitleMetadata::verifiedSidecar) + localSidecars)
            LocalMediaChapterLinks.add(binding.detailMetadataLayout, this@LocalMediaDescriptionFragment, item, offline, profileId)
            TranscriptDialog.addLocalButton(binding.detailMetadataLayout, this@LocalMediaDescriptionFragment, item, offline)
            if (!offline.staleDownload) {
                val tags = offline.sourceInfo?.tags ?: download?.tags.orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
                addMetadataItem(inflater, binding.detailMetadataLayout, false, R.string.metadata_tags, tags.joinToString(", "))
            }
        }
    }

    private fun showDownloadMetadata(download: FinishedMission, sourceServiceId: Int?) {
        val description = DownloadPlayback.description(download)
        if (description.isNotBlank()) {
            val service = DownloadedDescriptionLinks.sourceService(download.source, sourceServiceId)
            if (service != null) {
                // Hashtags use the original service, while local chapter links remain local.
                showLinkedDescription(Description(description, Description.PLAIN_TEXT), service, null)
                ContentTextActions.bindLongPress(this, binding.detailDescriptionView)
            } else {
                binding.detailDescriptionView.text = description
                binding.detailDescriptionView.setTextIsSelectable(true)
                binding.detailDescriptionView.visibility = View.VISIBLE
            }
        }
        val uploadDate = DownloadPlayback.parsedUploadDate(download)
            ?.let(Localization::formatDate)
            ?: DownloadPlayback.uploadDate(download)
        uploadDate?.let(::showPublishedDate)
    }

    private fun showPublishedDate(date: String) {
        binding.detailUploadDateView.text = getString(R.string.upload_date_text, date)
        binding.detailUploadDateView.visibility = View.VISIBLE
    }

    override fun displayDescription(): Description = Description.EMPTY_DESCRIPTION

    override fun getService(): StreamingService = error(
        "Local media descriptions do not use a streaming service"
    )

    override fun getServiceId(): Int = PlayQueueItem.LOCAL_SERVICE_ID

    override fun getStreamUrl(): String = item.url

    override fun getTags(): List<String> = emptyList()

    override fun setupMetadata(inflater: LayoutInflater, layout: LinearLayout) {
        binding.detailUploadDateView.visibility = View.GONE
    }

    private fun populateMetadata(
        inflater: LayoutInflater,
        metadata: LocalMediaTechnicalMetadata
    ) {
        val layout = binding.detailMetadataLayout
        layout.removeAllViews()

        addMetadataItem(
            inflater,
            layout,
            false,
            R.string.local_media_metadata_format,
            LocalMediaMetadataFormatter.format(item.mimeType)
        )
        addMetadataItem(
            inflater,
            layout,
            false,
            R.string.local_media_metadata_resolution,
            LocalMediaMetadataFormatter.resolution(metadata)
        )
        if (item.duration > 0) {
            addMetadataItem(
                inflater,
                layout,
                false,
                R.string.local_media_metadata_length,
                Localization.getDurationString(item.duration)
            )
        }
        if (metadata.capturedAtMillis > 0) {
            addMetadataItem(
                inflater,
                layout,
                false,
                R.string.local_media_metadata_captured_on,
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(
                    Date(metadata.capturedAtMillis)
                )
            )
        }

        fun row(label: Int, value: String) {
            if (value.isNotBlank()) addMetadataItem(inflater, layout, false, label, value)
        }
        row(R.string.local_media_metadata_artist, metadata.artist)
        row(R.string.local_media_metadata_album, metadata.album)
        row(R.string.local_media_metadata_genre, metadata.genre)
        row(R.string.playback_info_audio_codec, metadata.audioCodec)
        row(R.string.playback_info_video_codec, metadata.videoCodec)
        row(R.string.local_media_metadata_dynamic_range, metadata.dynamicRange)
        row(R.string.local_media_metadata_color_standard, metadata.colorStandard)
        if (metadata.frameRate > 0f) {
            val rate = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(metadata.frameRate)
            row(R.string.playback_info_frame_rate, getString(R.string.local_media_metadata_fps, rate))
        }
        if (metadata.videoBitrate > 0) {
            row(R.string.playback_info_video_bitrate, getString(R.string.local_media_audio_bitrate, metadata.videoBitrate / 1000))
        }
        if (metadata.videoBitDepth > 0) {
            row(R.string.local_media_metadata_video_bit_depth, getString(R.string.local_media_metadata_bits, metadata.videoBitDepth))
        }

        val audioQuality = formatAudioQuality(metadata)
        addMetadataItem(
            inflater,
            layout,
            false,
            R.string.local_media_metadata_audio_quality,
            audioQuality
        )
    }

    private fun showSubtitleMetadata(tracks: List<LocalSubtitleTrack>) {
        fun show(external: Boolean, label: Int) {
            val content = tracks.filter { it.external == external }.take(64).joinToString("\n") { track ->
                val language = track.language.ifBlank { getString(R.string.local_media_subtitle_language_unknown) }
                val attributes = buildList {
                    add(language)
                    add(track.format)
                    if (track.forced) add(getString(R.string.local_media_subtitle_forced))
                    if (track.default) add(getString(R.string.local_media_subtitle_default))
                }
                attributes.joinToString(" • ")
            }
            addMetadataItem(layoutInflater, binding.detailMetadataLayout, false, label, content)
        }
        show(false, R.string.local_media_subtitles_embedded)
        show(true, R.string.local_media_subtitles_external)
    }

    private fun formatAudioQuality(metadata: LocalMediaTechnicalMetadata): String {
        val values = buildList {
            if (metadata.audioSampleRate > 0) {
                val sampleRate = NumberFormat.getNumberInstance().apply {
                    maximumFractionDigits = 1
                }.format(metadata.audioSampleRate / 1_000.0)
                add(getString(R.string.local_media_sample_rate, sampleRate))
            }
            when (metadata.audioChannelCount) {
                1 -> add(getString(R.string.local_media_audio_mono))

                2 -> add(getString(R.string.local_media_audio_stereo))

                in 3..Int.MAX_VALUE -> add(
                    getString(
                        R.string.local_media_audio_channels,
                        metadata.audioChannelCount
                    )
                )
            }
            if (metadata.audioBitDepth > 0) {
                add(getString(R.string.local_media_metadata_bits, metadata.audioBitDepth))
            }
            if (metadata.audioBitrate > 0) {
                add(
                    getString(
                        R.string.local_media_audio_bitrate,
                        metadata.audioBitrate / 1_000
                    )
                )
            }
        }
        return values.joinToString(" • ")
    }

    companion object {
        private const val ARG_ITEM = "local_media_item"

        @JvmStatic
        fun newInstance(item: PlayQueueItem) = LocalMediaDescriptionFragment().apply {
            arguments = Bundle().apply { putSerializable(ARG_ITEM, item) }
        }
    }
}
