package org.schabi.newpipe.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import us.shandian.giga.get.FinishedMission

class DownloadCaptionGroupingTest {
    private fun mission(source: String, name: String, kind: Char, id: String): FinishedMission {
        return FinishedMission().apply {
            this.source = source
            this.displayName = name
            this.kind = kind
            this.syncId = id
        }
    }

    @Test
    fun groupsCompanionCaptionsWithoutMixingUnrelatedVideosOrSources() {
        val video = mission("source", "My Video.mp4", 'v', "v1")
        val english = mission("source", "My Video.en.srt", 's', "s1")
        val french = mission("source", "My Video.fr-FR.vtt", 's', "s2")
        val other = mission("different", "My Video.en.srt", 's', "s3")
        val unrelated = mission("source", "Another Video.en.srt", 's', "s4")
        val all = listOf(video, english, french, other, unrelated)
        assertEquals(listOf("en", "fr-FR"), DownloadCaptionGrouping.associated(video, all).map { it.second })
        assertEquals(2, DownloadCaptionGrouping.captionCounts(all)["v1"])
        assertTrue(DownloadCaptionGrouping.associated(english, all).isEmpty())
    }

    @Test
    fun groupsStandaloneDownloadNamesForSupportedFormatsAndLanguageTags() {
        val video = mission("source", "My Video.mp4", 'v', "video")
        val captions = listOf(
            mission("source", "My Video-en.srt", 's', "english"),
            mission("source", "My Video-pt-BR.vtt", 's', "portuguese"),
            mission("source", "My Video-zh-Hant.ttml", 's', "chinese")
        )
        assertEquals(listOf("en", "pt-BR", "zh-Hant"), DownloadCaptionGrouping.associated(video, captions).map { it.second })
        assertEquals(3, DownloadCaptionGrouping.captionCounts(listOf(video) + captions)["video"])
    }

    @Test
    fun standaloneMatchingPreservesTheEntireVideoBasename() {
        val video = mission("source", "Part-one.final.mp4", 'v', "video")
        val expected = mission("source", "part-one.FINAL-en.SRT", 's', "caption")
        val unrelated = listOf(
            mission("source", "Part-one-en.srt", 's', "missing-suffix"),
            mission("source", "Part-one.final extra-en.srt", 's', "different-root"),
            mission("source", "Another Video-en.srt", 's', "other-title")
        )
        assertEquals(listOf(expected to "en"), DownloadCaptionGrouping.associated(video, unrelated + expected))
    }

    @Test
    fun rejectsWrongSourcesKindsUnsupportedExtensionsAndMalformedLanguageSuffixes() {
        val video = mission("source", "My Video.mp4", 'v', "video")
        val rejected = listOf(
            mission("different", "My Video-en.srt", 's', "wrong-source"),
            mission("source", "My Video-en.srt", 'v', "wrong-kind"),
            mission("source", "My Video-en.srt", 's', "video"),
            mission("source", "My Video-en.ass", 's', "unsupported"),
            mission("source", "My Video-en.srt.backup", 's', "extra-extension"),
            mission("source", "My Video-en.extra.srt", 's', "extra-suffix"),
            mission("source", "My Video-.srt", 's', "empty-language"),
            mission("source", "My Video.srt", 's', "untagged"),
            mission("source", "My Video-English captions.srt", 's', "invalid-language")
        )
        assertTrue(DownloadCaptionGrouping.associated(video, rejected).isEmpty())
        assertEquals(0, DownloadCaptionGrouping.captionCounts(listOf(video) + rejected)["video"])
    }

    @Test
    fun acceptsOnlyGeneratedCollisionSuffixesWithMatchingSource() {
        val video = mission("source", "My Video(1).mp4", 'v', "video")
        val original = mission("source", "My Video-en.srt", 's', "original")
        val duplicate = mission("source", "My Video-pt-BR(2).vtt", 's', "duplicate")
        val companion = mission("source", "My Video(1).zh-Hant(999).ttml", 's', "companion")
        val rejected = listOf(
            mission("different", "My Video-en(1).srt", 's', "other-source"),
            mission("source", "My Video extra-en(1).srt", 's', "other-title"),
            mission("source", "My Video-en(0).srt", 's', "zero"),
            mission("source", "My Video-en(1000).srt", 's', "outside-range"),
            mission("source", "My Video-en(01).srt", 's', "leading-zero"),
            mission("source", "My Video-en(other).srt", 's', "not-generated")
        )
        val all = listOf(video, original, duplicate, companion) + rejected
        assertEquals(
            listOf(original to "en", duplicate to "pt-BR", companion to "zh-Hant"),
            DownloadCaptionGrouping.associated(video, all)
        )
        assertEquals(3, DownloadCaptionGrouping.captionCounts(all)["video"])
    }

    @Test
    fun acceptsDuplicateCaptionForOriginalVideoButNotUnknownSources() {
        val video = mission("source", "My Video.mp4", 'v', "video")
        val caption = mission("source", "My Video-en(1).srt", 's', "caption")
        assertEquals(listOf(caption to "en"), DownloadCaptionGrouping.associated(video, listOf(caption)))

        val unknown = mission("", "My Video.mp4", 'v', "unknown")
        val unknownCaption = mission("", "My Video-en(1).srt", 's', "unknown-caption")
        assertTrue(DownloadCaptionGrouping.associated(unknown, listOf(unknownCaption)).isEmpty())
    }
}
