/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.fragments.detail

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Locale
import org.schabi.newpipe.extractor.stream.SubtitlesStream

internal data class LocalSubtitleTrack(
    val language: String,
    val format: String,
    val external: Boolean = false,
    val forced: Boolean = false,
    val default: Boolean = false
)

/** Metadata-only discovery. Never obtains broader permissions or reads arbitrary sidecar bodies. */
internal object LocalSubtitleMetadata {
    private val extensions = mapOf("srt" to "SRT", "vtt" to "WebVTT", "ttml" to "TTML", "ass" to "ASS", "ssa" to "SSA")
    private val languagePattern = Regex("[A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{2,8}){0,3}")
    private val subtitleMimes = setOf(
        "application/x-subrip", "application/ttml+xml", "application/x-mp4-vtt",
        "application/cea-608", "application/cea-708", "application/x-mp4-cea-608",
        "application/vobsub", "application/pgs", "application/dvbsubs",
        "application/x-quicktime-tx3g", "application/x-ssa", "application/x-ass", "application/x-sami"
    )

    fun embedded(formats: List<MediaFormat>): List<LocalSubtitleTrack> = formats.take(128).mapNotNull { format ->
        val mime = text(format, MediaFormat.KEY_MIME).lowercase(Locale.ROOT)
        if (!mime.startsWith("text/") && mime !in subtitleMimes) return@mapNotNull null
        LocalSubtitleTrack(
            language = text(format, MediaFormat.KEY_LANGUAGE),
            format = mime,
            forced = flag(format, "is-forced-subtitle"),
            default = flag(format, "is-default")
        )
    }.take(64)

    fun verifiedSidecar(stream: SubtitlesStream): LocalSubtitleTrack? {
        if (!stream.isUrl || Uri.parse(stream.content).scheme !in setOf("file", "content")) return null
        val format = stream.format?.suffix?.let { extensions[it.lowercase(Locale.ROOT)] } ?: return null
        return LocalSubtitleTrack(stream.languageTag.orEmpty().take(64), format, external = true)
    }

    fun localSidecars(context: Context, mediaUri: String, knownUris: Set<String>): List<LocalSubtitleTrack> {
        val uri = Uri.parse(mediaUri)
        return runCatching {
            when (uri.scheme) {
                "file" -> fileSidecars(uri, knownUris)
                "content" -> grantedDocumentSidecars(context, uri, knownUris)
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    private fun fileSidecars(uri: Uri, knownUris: Set<String>): List<LocalSubtitleTrack> {
        val media = File(uri.path ?: return emptyList())
        val parent = media.parentFile ?: return emptyList()
        if (!media.isFile || !parent.isDirectory) return emptyList()
        return Files.newDirectoryStream(parent.toPath()).use { children ->
            children.asSequence().take(2048).mapNotNull { file ->
                if (Thread.currentThread().isInterrupted || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return@mapNotNull null
                if (Uri.fromFile(file.toFile()).toString() in knownUris) return@mapNotNull null
                match(media.name, file.fileName.toString())
            }.take(64).toList()
        }
    }

    // External-storage document IDs have a documented path form; other providers may use
    // opaque identifiers, so never guess their parent or expand a single-file grant.
    private fun grantedDocumentSidecars(context: Context, uri: Uri, knownUris: Set<String>): List<LocalSubtitleTrack> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return emptyList()
        if (uri.authority != "com.android.externalstorage.documents" || !DocumentsContract.isTreeUri(uri)) return emptyList()
        val documentId = DocumentsContract.getDocumentId(uri)
        val treeId = DocumentsContract.getTreeDocumentId(uri).trimEnd('/')
        val parent = documentId.substringBeforeLast('/', missingDelimiterValue = documentId.substringBefore(':') + ":")
        if (documentId == treeId || parent != treeId && !parent.startsWith(treeId + if (treeId.endsWith(':')) "" else "/")) return emptyList()
        val granted = context.contentResolver.persistedUriPermissions.any { permission ->
            permission.isReadPermission && permission.uri.authority == uri.authority &&
                DocumentsContract.isTreeUri(permission.uri) && DocumentsContract.getTreeDocumentId(permission.uri) == treeId
        }
        if (!granted) return emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        val mediaName = documentId.substringAfterLast('/').substringAfter(':')
        return context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            val result = mutableListOf<LocalSubtitleTrack>()
            var examined = 0
            while (examined++ < 2048 && result.size < 64 && !Thread.currentThread().isInterrupted && cursor.moveToNext()) {
                val childId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                if (cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val childUri = DocumentsContract.buildDocumentUriUsingTree(uri, childId)
                if (childUri.toString() in knownUris) continue
                match(mediaName, name)?.let(result::add)
            }
            result
        }.orEmpty()
    }

    internal fun match(mediaName: String, captionName: String): LocalSubtitleTrack? {
        val base = mediaName.substringBeforeLast('.', "")
        if (base.isBlank()) return null
        val format = extensions[captionName.substringAfterLast('.', "").lowercase(Locale.ROOT)] ?: return null
        val captionBase = captionName.substringBeforeLast('.')
        if (captionBase.equals(base, true)) return LocalSubtitleTrack("", format, external = true)
        if (!captionBase.startsWith("$base.", ignoreCase = true)) return null
        val suffix = captionBase.substring(base.length + 1)
        val parts = suffix.split('.', limit = 4)
        if (parts.any { it.isBlank() } || parts.size > 3) return null
        val lang = parts.first().takeIf(languagePattern::matches)
        val flags = parts.drop(if (lang == null) 0 else 1).map { it.lowercase(Locale.ROOT) }
        if (flags.any { it != "forced" && it != "default" } || flags.distinct().size != flags.size) return null
        return LocalSubtitleTrack(
            language = lang.orEmpty().replace('_', '-'),
            format = format,
            external = true,
            forced = "forced" in flags,
            default = "default" in flags
        )
    }

    private fun text(format: MediaFormat, key: String): String = runCatching { format.getString(key).orEmpty().trim().take(128) }.getOrDefault("")
    private fun flag(format: MediaFormat, key: String): Boolean = runCatching { format.getInteger(key) == 1 }.getOrDefault(false)
}
