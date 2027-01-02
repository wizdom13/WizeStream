/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.download

import android.content.Context
import android.graphics.Bitmap
import coil3.executeBlocking
import coil3.imageLoader
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import org.schabi.newpipe.extractor.services.rss.RssLinks
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.image.CoilHelper
import org.schabi.newpipe.util.image.ExtractorImageCompat
import org.schabi.newpipe.util.image.ImageStrategy
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.get.Mission

/** Serialize completion and removal in download-manager order. Never block the audio transfer on artwork. */
internal object PodcastCovers {
    private val writer = Executors.newSingleThreadExecutor()

    private fun store(context: Context) = CoverFiles(File(context.noBackupFilesDir, "podcast-covers"))

    @JvmStatic
    fun prepare(context: Context, mission: DownloadMission, info: StreamInfo, automaticProfile: String?) {
        if (mission.kind != 'a' || !RssLinks.isEpisodeUrl(mission.source.orEmpty()) ||
            !ImageStrategy.shouldLoadImages() || IncognitoMode.isEnabled(context)
        ) {
            return
        }
        mission.podcastCoverProfile = automaticProfile ?: ProfileManager.getActiveProfileId(context)
        mission.podcastShowArtwork = ImageStrategy.choosePreferredImage(ExtractorImageCompat.uploaderAvatarImages(info))
    }

    @JvmStatic
    fun completed(context: Context, mission: DownloadMission) {
        val profile = mission.podcastCoverProfile ?: return
        val uri = mission.storage?.uri?.toString() ?: return
        val urls = listOfNotNull(mission.thumbnailUrl, mission.podcastShowArtwork).distinct()
        writer.execute {
            for (url in urls) {
                if (!url.startsWith("https://") && !url.startsWith("http://")) continue
                if (!ImageStrategy.shouldLoadImages() || IncognitoMode.isEnabled(context) ||
                    profile != ProfileManager.getActiveProfileId(context)
                ) {
                    return@execute
                }
                if (runCatching {
                        store(context).save(profile, uri, url) { file ->
                            val request = CoilHelper.getImageRequest(context, url, 0, false)
                                .allowHardware(false).size(512).build()
                            val result = context.imageLoader.executeBlocking(request) as? SuccessResult ?: return@save false
                            val bitmap = result.image.toBitmap()
                            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        }
                    }.getOrDefault(false)
                ) {
                    break
                }
            }
        }
    }

    @JvmStatic
    fun forget(context: Context, mission: Mission) {
        if (!RssLinks.isEpisodeUrl(mission.source.orEmpty())) return
        val uri = mission.storage?.uri?.toString() ?: return
        writer.execute { runCatching { store(context).remove(uri) } }
    }

    fun find(context: Context, uri: String): File? = runCatching {
        if (!ImageStrategy.shouldLoadImages()) return null
        store(context).find(ProfileManager.getActiveProfileId(context), uri)
    }.getOrNull()
}

/** An opaque per-download reference allows many episodes to share one show image. Single writer. */
internal class CoverFiles(private val root: File) {
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun ref(uri: String) = File(root, digest(uri) + ".ref")

    fun find(profile: String, uri: String): File? {
        val reference = ref(uri).takeIf { it.isFile }?.readText() ?: return null
        if (!reference.startsWith(digest(profile) + "-") || !reference.matches(Regex("[a-f0-9]{64}-[a-f0-9]{64}"))) return null
        return File(root, reference).takeIf { it.isFile }
    }

    fun save(profile: String, uri: String, url: String, write: (File) -> Boolean): Boolean {
        root.mkdirs()
        val image = File(root, digest(profile) + "-" + digest(url))
        val reference = ref(uri)
        if (reference.isFile && reference.readText() != image.name) remove(uri)
        val temp = File.createTempFile("cover", ".tmp", root)
        try {
            if (!image.isFile && (!write(temp) || temp.length() !in 1L..524288L || !temp.renameTo(image))) return false
            temp.writeText(image.name)
            return temp.renameTo(reference)
        } finally {
            temp.delete()
        }
    }

    fun remove(uri: String) {
        val reference = ref(uri)
        if (!reference.isFile) return
        val key = reference.readText()
        if (!reference.delete() || !key.matches(Regex("[a-f0-9]{64}-[a-f0-9]{64}"))) return
        val files = root.listFiles() ?: return
        if (files.none { it.extension == "ref" && it.readText() == key }) File(root, key).delete()
    }
}
