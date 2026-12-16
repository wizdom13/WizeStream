/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.extractor.services.youtube.extractors

import com.grack.nanojson.JsonObject
import org.schabi.newpipe.extractor.Extractor
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.localization.TimeAgoParser
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.timeago.patterns.en

/** Watch-next follows the service locale; also accept English dates supplied by the provider. */
internal class YoutubeWatchNextDates(private val localized: TimeAgoParser) : TimeAgoParser(en.getInstance(), REQUEST_LOCALE) {
    override fun parse(textualDate: String): DateWrapper {
        val text = textualDate.trim().replace('\u00a0', ' ').replace('\u202f', ' ')
        // A channel such as "Last Week Tonight" also contains a time unit.
        if (text.length > 128) throw ParsingException("Invalid related date")
        val match = compact.matchEntire(text)
        if (match != null) {
            val unit = units.getValue(match.groupValues[2])
            return super.parse("${match.groupValues[1]} $unit ago")
        }
        if (english.matches(text)) return super.parse(text)
        if (localized.localization?.languageCode != "en" && text.any(Char::isDigit)) {
            return localized.parse(text)
        }
        throw ParsingException("Unrecognized related date")
    }

    companion object {
        @JvmField
        val REQUEST_LOCALE = Localization("en")

        /** Keep player requests in English but use the service language for watch-next metadata. */
        @JvmStatic
        fun requestLocale(extractor: Extractor): Localization = Localization(extractor.extractorLocalization.languageCode)

        private val units = mapOf("s" to "seconds", "m" to "minutes", "h" to "hours", "d" to "days", "w" to "weeks", "mo" to "months", "y" to "years")
        private val compact = Regex("""([0-9]{1,5})(mo|[smhdwy])\s+ago""")
        private val english = Regex(
            """(?:(?:streamed|premiered|uploaded)\s+)?(?:[0-9]{1,5}|an?)\s+(?:second|minute|hour|day|week|month|year)s?\s+ago""",
            RegexOption.IGNORE_CASE
        )
    }
}

/** Keep provider labels without inventing a timestamp for imprecise text. */
internal class YoutubeRelatedLockup(private val model: JsonObject, parser: TimeAgoParser) : YoutubeLockupStreamInfoItemExtractor(model, parser) {
    private val label by lazy(LazyThreadSafetyMode.NONE) { readLabel() }

    override fun getTextualUploadDate(): String? = label

    private fun readLabel(): String? {
        if (streamType == StreamType.LIVE_STREAM) return null
        super.getTextualUploadDate()?.let { return it }
        if (upcomingStatus == true) return null
        val rows = model.getObject("metadata").getObject("lockupMetadataViewModel")
            .getObject("metadata").getObject("contentMetadataViewModel").getArray("metadataRows")
        val row = rows.filterIsInstance<JsonObject>().lastOrNull { it.has("metadataParts") } ?: return null
        val parts = row.getArray("metadataParts")
        if (parts.size < 2) return null
        val text = parts.getObject(parts.size - 1).getObject("text")
        if (text.has("commandRuns")) return null
        return text.getString("content")?.trim()?.takeIf { it.lowercase() in labels }
    }

    override fun getUploadDate(): DateWrapper? {
        val text = label ?: return null
        if (text.lowercase() in labels) return null
        return super.getUploadDate()
    }

    private companion object {
        val labels = setOf("just now", "moments ago", "yesterday")
    }
}
