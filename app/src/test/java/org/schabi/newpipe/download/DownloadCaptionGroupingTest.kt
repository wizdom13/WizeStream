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
}
