package org.schabi.newpipe.recommendations

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.preference.PreferenceManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.MetaInfo
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeContentDisclosure
import org.schabi.newpipe.extractor.stream.ProviderContentDisclosure
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.settings.tabs.Tab
import org.schabi.newpipe.util.ContentBlockingHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalRecommendationsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(LocalRecommendations.PREFERENCES, Context.MODE_PRIVATE)
    private val profile get() = ProfileManager.getActiveProfileId(context)

    @Test
    fun optionalPagingRetainsRecentSuggestionsWithoutChangingDefaultLimit() {
        enable(LocalRecommendations.EXTENDED_FEED to true)
        repeat(3) { batch ->
            LocalRecommendations.observe(context, List(150) { item("video${batch * 150 + it}") })
        }
        val ranked = LocalRecommendations.feed(context, 0)
        assertEquals(400, ranked.size)
        val filtered = ranked.take(87)
        val pages = RecommendationPages(filtered, true)
        assertEquals(filtered.take(40), pages.next())
        assertEquals(filtered.slice(40..79), pages.next())
        assertEquals(filtered.drop(80), pages.next())
        assertFalse(pages.hasMore)
        assertTrue(pages.next().isEmpty())
        enable(LocalRecommendations.EXTENDED_FEED to false)
        assertEquals(200, model().getJSONArray("candidates").length())
        val normal = LocalRecommendations.feed(context, 0)
        assertEquals((250..449).map { "video$it" }.toSet(), normal.map { it.name }.toSet())
        assertEquals(normal, RecommendationPages(normal).next())
    }

    @Before
    fun setup() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        prefs.edit().clear().commit()
        TastePlaybackTime.preferences(context).edit().clear().commit()
    }

    private fun item(name: String, service: Int = 0, short: Boolean = false) = StreamInfoItem(service, "https://example.org/$name", name, StreamType.VIDEO_STREAM).apply {
        uploaderName = "Channel"
        isShortFormContent = short
        duration = 120
    }
    private fun enable(vararg settings: Pair<String, Boolean>) = LocalRecommendations.configure(context, mapOf("enabled" to true, *settings), "")
    private fun search(text: String, service: Int = 0) = LocalRecommendations.searched(context, service, text, profile)
    private fun model() = JSONObject(prefs.getString("$profile:model", "{}").orEmpty())

    @Test
    fun disabledByDefaultAndIncognitoNeitherLearnsNorPersonalizes() {
        val items = listOf(item("cooking"), item("astronomy"))
        LocalRecommendations.observe(context, items)
        assertTrue(prefs.all.isEmpty())
        enable()
        search("astronomy")
        LocalRecommendations.observe(context, items)
        assertEquals("astronomy", LocalRecommendations.rank(context, items).first().name)
        IncognitoMode.setEnabled(context, true)
        val before = prefs.all.toMap()
        search("cooking")
        LocalRecommendations.observe(context, listOf(item("private")))
        LocalRecommendations.watched(context, info("private"), 30)
        assertEquals(before, prefs.all)
        assertEquals(items, LocalRecommendations.rank(context, items))
        assertTrue(LocalRecommendations.feed(context, 0).isEmpty())
    }

    @Test
    fun forYouPreservesChannelAvatarsAcrossModelPersistence() {
        enable()
        val avatarUrl = "https://example.org/channel-avatar.jpg"
        val astronomy = item("astronomy").apply { uploaderAvatarUrl = avatarUrl }
        LocalRecommendations.observe(context, listOf(astronomy))

        assertEquals(avatarUrl, LocalRecommendations.feed(context, 0).single().uploaderAvatarUrl)
        val stored = model()
        assertEquals(avatarUrl, stored.getJSONArray("candidates").getJSONObject(0).getString("avatar"))

        // Existing users may have saved recommendations from before this field was added.
        stored.getJSONArray("candidates").getJSONObject(0).remove("avatar")
        prefs.edit().putString("$profile:model", stored.toString()).commit()
        assertEquals(1, LocalRecommendations.feed(context, 0).size)
    }

    @Test
    fun feedSnapshotMatchesFeedAndInterestSummary() {
        enable()
        search("astronomy galaxies")
        LocalRecommendations.observe(context, listOf(item("astronomy"), item("galaxies")))
        val snapshot = LocalRecommendations.feedSnapshot(context, 0)
        assertEquals(LocalRecommendations.feed(context, 0).map { it.url }, snapshot.items.map { it.url })
        assertEquals(LocalRecommendations.tasteSummary(context).interests, snapshot.interests)
    }

    @Test
    fun pauseFreezesLearningAndResetDoesNotDeleteHistoryPreferences() {
        enable()
        search("astronomy")
        LocalRecommendations.observe(context, listOf(item("astronomy")))
        enable("paused" to true)
        val before = model().toString()
        search("cooking")
        LocalRecommendations.observe(context, listOf(item("cooking")))
        assertEquals(before, model().toString())
        assertEquals(1, LocalRecommendations.feed(context, 0).size)
        LocalRecommendations.reset(context)
        assertTrue(LocalRecommendations.feed(context, 0).isEmpty())
        assertTrue(LocalRecommendations.setting(context, "enabled"))
        assertTrue(LocalRecommendations.setting(context, "paused"))
    }

    @Test
    fun profilesAndServicesDoNotShareInterestsOrCandidates() {
        enable()
        val original = profile
        search("astronomy")
        LocalRecommendations.observe(context, listOf(item("astronomy"), item("foreign", 1)))
        assertEquals(listOf("astronomy"), LocalRecommendations.feed(context, 0).map { it.name })
        assertEquals(0.0, LocalRecommendations.score(mapOf("0:astronomy" to 2.0), 1, "astronomy"), 0.0)
        val other = ProfileManager.createProfile(context, "Other")!!
        assertTrue(ProfileManager.setActiveProfile(context, other.id))
        assertFalse(LocalRecommendations.enabled(context))
        enable()
        LocalRecommendations.searched(context, 0, "late original profile query", original)
        assertTrue(LocalRecommendations.feed(context, 0).isEmpty())
        assertFalse(prefs.contains("$profile:model"))
        assertTrue(ProfileManager.setActiveProfile(context, original))
        assertEquals(1, LocalRecommendations.feed(context, 0).size)
        assertTrue(ProfileManager.deleteProfile(context, other.id))
        assertFalse(prefs.all.keys.any { it.startsWith("${other.id}:") })
    }

    @Test
    fun capturedProfileEventsNeverLearnUnderTheNextActiveProfile() {
        enable()
        val original = profile
        val other = ProfileManager.createProfile(context, "Second profile")!!
        enable()
        val target = item("queued")
        LocalRecommendations.observe(context, listOf(target), original)
        LocalRecommendations.watched(context, info("queued"), 30, original)
        LocalRecommendations.liked(context, info("queued"), true, original)
        assertFalse(prefs.contains(other.id + ":model"))

        assertTrue(ProfileManager.setActiveProfile(context, original))
        LocalRecommendations.observe(context, listOf(target), original)
        assertTrue(LocalRecommendations.feed(context, 0).any { it.url == target.url })
        assertFalse(prefs.contains(other.id + ":model"))
    }

    @Test
    fun excludesBlockedWatchedAndQueuedVideosWithoutAutoplayFallback() {
        enable("autoplay" to true, "shorts" to true)
        val excluded = item("astronomy")
        val blocked = item("blocked")
        val watched = item("watched")
        val next = item("next", short = true)
        val items = listOf(excluded, blocked, watched, next)
        LocalRecommendations.observe(context, items)
        LocalRecommendations.exclude(context, excluded)
        ContentBlockingHelper.blockVideo(context, blocked)
        LocalRecommendations.watched(context, info("watched"), 0)
        assertEquals(listOf(next.url), LocalRecommendations.rank(context, items).map { it.url })
        assertEquals(next, LocalRecommendations.autoplay(context, items, 0, true, emptySet()))
        assertNull(LocalRecommendations.autoplay(context, items, 0, true, setOf(next.url)))
        assertEquals(listOf(next), LocalRecommendations.shorts(context, items))
    }

    @Test
    fun manuallyMarkedWatchedAffectsLocalRecommendationsAndUnwatchRestoresCandidate() {
        enable()
        val video = item("manual-watch")
        LocalRecommendations.observe(context, listOf(video))
        assertEquals(listOf(video.url), LocalRecommendations.rank(context, listOf(video)).map { it.url })

        LocalRecommendations.manuallySetWatched(context, video, true, profile)
        assertTrue(LocalRecommendations.rank(context, listOf(video)).isEmpty())
        assertTrue(LocalRecommendations.feed(context, 0).none { it.url == video.url })

        LocalRecommendations.manuallySetWatched(context, video, false, profile)
        assertEquals(listOf(video.url), LocalRecommendations.rank(context, listOf(video)).map { it.url })
    }

    @Test
    fun togglingManualWatchRestoresExactScoresAndCandidatesEvenAfterMetadataChanges() {
        enable()
        val video = item("architecture")
        LocalRecommendations.observe(context, listOf(video))
        search("astronomy")
        val prior = model().toString()
        repeat(3) {
            LocalRecommendations.manuallySetWatched(context, video, true, profile)
            LocalRecommendations.manuallySetWatched(context, video, true, profile)
            assertEquals(1, model().getJSONArray("manualWatches").length())
            val taste = LocalRecommendations.tasteSummary(context)
            assertTrue("architecture" in taste.interests)
            assertTrue("Channel" in taste.channels)
            LocalRecommendations.manuallySetWatched(context, item("architecture").apply { uploaderName = "Renamed" }, false, profile)
            assertEquals(prior, model().toString())
        }
    }

    @Test
    fun undoRemovesOnlyTheMatchingBatchAndPreservesLaterPlaybackAndSearch() {
        enable()
        val earlier = item("earlier")
        val marked = item("architecture")
        val played = item("astronomy")
        LocalRecommendations.manuallySetWatched(context, earlier, true, profile)
        LocalRecommendations.markManual(context, profile, listOf(earlier, marked, played), "batch")
        LocalRecommendations.watched(context, info("astronomy"), 30, profile)
        search("history")
        val playback = model().getJSONObject("weights").toString()
        val channels = model().getJSONObject("channels").toString()
        LocalRecommendations.undoManualBatch(context, profile, "stale")
        assertEquals(3, model().getJSONArray("manualWatches").length())
        LocalRecommendations.undoManualBatch(context, profile, "batch")
        LocalRecommendations.undoManualBatch(context, profile, "batch")
        assertEquals(1, model().getJSONArray("manualWatches").length())
        assertEquals(playback, model().getJSONObject("weights").toString())
        assertEquals(channels, model().getJSONObject("channels").toString())
        assertEquals(listOf(marked.url), LocalRecommendations.rank(context, listOf(played, earlier, marked)).map { it.url })
        assertFalse("architecture" in LocalRecommendations.tasteSummary(context).interests)
    }

    @Test
    fun manualWatchedActionsRespectPauseIncognitoAndProfileSeparation() {
        enable("paused" to true)
        val video = item("private-manual")
        LocalRecommendations.manuallySetWatched(context, video, true, profile)
        assertTrue(LocalRecommendations.rank(context, listOf(video)).isEmpty())
        assertEquals(0, model().optJSONObject("weights")?.length() ?: 0)

        val prior = prefs.getString("$profile:model", null)
        IncognitoMode.setEnabled(context, true)
        LocalRecommendations.manuallySetWatched(context, video, false, profile)
        assertEquals(prior, prefs.getString("$profile:model", null))
    }

    @Test
    fun topicExclusionsAndDisabledHistoryAreRespected() {
        enable()
        val defaults = PreferenceManager.getDefaultSharedPreferences(context)
        defaults.edit().putBoolean(context.getString(R.string.enable_search_history_key), false)
            .putBoolean(context.getString(R.string.enable_watch_history_key), false).commit()
        search("astronomy")
        LocalRecommendations.watched(context, info("astronomy"), 60)
        assertFalse(prefs.contains("$profile:model"))
        LocalRecommendations.configure(context, mapOf("enabled" to true), "astronomy")
        assertEquals(listOf("cooking"), LocalRecommendations.rank(context, listOf(item("astronomy"), item("cooking"))).map { it.name })
    }

    @Test
    fun shortFormRankingPenaltiesAreExplicitAndExplained() {
        enable()
        val short = item("short", short = true)
        val brief = item("brief").apply { duration = 299 }
        val long = item("long").apply { duration = 300 }

        assertEquals(0.0, LocalRecommendations.rankingPenalty(context, short), 0.0)
        assertEquals(0.0, LocalRecommendations.rankingPenalty(context, brief), 0.0)

        enable("reduce_shorts" to true, "reduce_short_videos" to true)
        assertEquals(2.0, LocalRecommendations.rankingPenalty(context, short), 0.0)
        assertEquals(1.0, LocalRecommendations.rankingPenalty(context, brief), 0.0)
        assertEquals(0.0, LocalRecommendations.rankingPenalty(context, long), 0.0)
        assertEquals(long, LocalRecommendations.rank(context, listOf(short, brief, long)).first())
        assertTrue(LocalRecommendations.explanation(context, short).contains("Shorts"))
        assertTrue(LocalRecommendations.explanation(context, brief).contains("under 5 minutes"))
    }

    @Test
    fun typedProviderDisclosureIsOptInAndUnknownTextNeverPenalized() {
        val marked = item("ordinary").apply {
            contentDisclosure = ProviderContentDisclosure.YOUTUBE_HOW_THIS_WAS_MADE
        }
        val unknown = item("Made with AI synthetic generated")
        val otherService = item("other", service = 1).apply {
            contentDisclosure = ProviderContentDisclosure.YOUTUBE_HOW_THIS_WAS_MADE
        }
        enable()
        assertEquals(0.0, LocalRecommendations.rankingPenalty(context, marked), 0.0)
        enable("reduce_disclosed_ai" to true)
        assertEquals(1.0, LocalRecommendations.rankingPenalty(context, marked), 0.0)
        assertEquals(0.0, LocalRecommendations.rankingPenalty(context, unknown), 0.0)
        assertEquals(0.0, LocalRecommendations.rankingPenalty(context, otherService), 0.0)
        assertEquals(unknown, LocalRecommendations.rank(context, listOf(marked, unknown)).first())
    }

    @Test
    fun typedDisclosureSurvivesLocalCandidateRoundTripAndUnknownOldRecordsRemainNeutral() {
        enable("reduce_disclosed_ai" to true)
        val marked = item("explicit").apply {
            contentDisclosure = ProviderContentDisclosure.YOUTUBE_HOW_THIS_WAS_MADE
        }
        LocalRecommendations.observe(context, listOf(marked))
        assertEquals(
            ProviderContentDisclosure.YOUTUBE_HOW_THIS_WAS_MADE,
            LocalRecommendations.feed(context, 0).single().contentDisclosure
        )
        val saved = model()
        saved.getJSONArray("candidates").getJSONObject(0).remove("disclosure")
        prefs.edit().putString("$profile:model", saved.toString()).commit()
        assertNull(LocalRecommendations.feed(context, 0).single().contentDisclosure)
    }

    @Test
    fun providerDisclosedAiVideoHasLessPassiveLearningInfluence() {
        enable("reduce_disclosed_ai" to true)
        val disclosure = YoutubeContentDisclosure(
            "Made with AI",
            "Sounds or visuals were altered or generated."
        )
        LocalRecommendations.watched(
            context,
            info("astronomy", metaInfo = listOf(disclosure)),
            30
        )
        val reduced = model().getJSONObject("weights").getDouble("0:astronomy")

        LocalRecommendations.reset(context)
        enable("reduce_disclosed_ai" to false)
        LocalRecommendations.watched(context, info("astronomy"), 30)
        val normal = model().getJSONObject("weights").getDouble("0:astronomy")

        assertEquals(normal * 0.10, reduced, 0.0001)
    }

    @Test
    fun removedInterestCannotBeLearnedAgainFromSearch() {
        enable()
        search("astronomy")
        assertTrue("astronomy" in LocalRecommendations.tasteSummary(context).interests)

        LocalRecommendations.removeInterests(context, profile, setOf("astronomy"))
        search("astronomy geology")

        val interests = LocalRecommendations.tasteSummary(context).interests
        assertFalse("astronomy" in interests)
        assertTrue("geology" in interests)
    }

    @Test
    fun twoTitleInterestsWinANearTieOnlyInForYou() {
        enable()
        search("bat fruit baseball")
        search("baseball")
        val single = item("Baseball")
        val pair = item("Fruit BAT")
        val rows = listOf(single, pair)
        LocalRecommendations.observe(context, rows)
        val before = prefs.all.toMap()

        assertEquals(listOf(pair.url, single.url), LocalRecommendations.feed(context, 0).map { it.url })
        assertEquals(context.getString(R.string.local_recommendations_reason_pair, "fruit", "bat"), LocalRecommendations.explanation(context, pair))
        assertEquals(rows, LocalRecommendations.rank(context, rows))
        assertEquals(rows, LocalRecommendations.autoplayRank(context, rows, true))
        assertEquals(0, LocalRecommendations.relevanceOrder(context, rows)["0:${single.url}"])
        assertEquals(before, prefs.all)

        search("baseball")
        assertEquals(single.url, LocalRecommendations.feed(context, 0).first().url)
    }

    @Test
    fun titlePairsIgnoreRepetitionNumbersAndUploaderMatches() {
        enable()
        search("bat fruit 2026")
        val title = item("bat fruit")
        val uploader = item("bat").apply { uploaderName = "Fruit" }
        val numeric = item("Bat 2026")
        LocalRecommendations.observe(context, listOf(uploader, numeric, title))
        assertEquals(title.url, LocalRecommendations.feed(context, 0).first().url)
        for (row in listOf(item("bat BAT Bat"), uploader, numeric)) {
            assertEquals(context.getString(R.string.local_recommendations_reason_interest, "bat"), LocalRecommendations.explanation(context, row))
        }
        LocalRecommendations.removeInterests(context, profile, setOf("fruit"))
        assertEquals(context.getString(R.string.local_recommendations_reason_interest, "bat"), LocalRecommendations.explanation(context, title))
    }

    @Test
    fun explainsTheTwoStrongestDistinctTitleInterestsWithTheirAccents() {
        enable()
        search("agüita cañón colorado")
        search("cañón colorado")
        val pair = item("Agüita CAÑÓN Colorado")
        assertEquals(context.getString(R.string.local_recommendations_reason_pair, "cañón", "colorado"), LocalRecommendations.explanation(context, pair))
        assertEquals(context.getString(R.string.local_recommendations_reason_interest, "colorado"), LocalRecommendations.explanation(context, item("canon Colorado")))
        assertEquals(context.getString(R.string.local_recommendations_reason_local), LocalRecommendations.explanation(context, item("cañón Colorado", 1)))
        IncognitoMode.setEnabled(context, true)
        assertEquals(context.getString(R.string.local_recommendations_reason_local), LocalRecommendations.explanation(context, pair))
    }

    @Test
    fun multipleMatchesHaveOneCappedBonusAndRespectPenaltyReasons() {
        enable("reduce_shorts" to true)
        repeat(3) { search("space telescope nebula") }
        val title = item("Space telescope nebula")
        val channel = item("Space").apply { uploaderName = "Telescope nebula" }
        val short = item("Telescope nebula space", short = true)
        LocalRecommendations.observe(context, listOf(channel, short, title))
        assertEquals(listOf(title.url, channel.url, short.url), LocalRecommendations.feed(context, 0).map { it.url })
        assertEquals(context.getString(R.string.local_recommendations_reason_reduce_shorts), LocalRecommendations.explanation(context, short))
    }

    @Test
    fun oneBonusIsLimitedByBothTheWeakerTermAndTheCap() {
        enable()
        val above = item("Above")
        val below = item("Below")
        val pair = item("Fruit bat")
        LocalRecommendations.observe(context, listOf(above, below, pair))
        fun verify(weaker: Double, expected: Double) {
            val total = 5.0 + weaker + expected
            val weights = JSONObject().put("0:fruit", 5.0).put("0:bat", weaker)
                .put("0:above", total + 0.01).put("0:below", total - 0.01)
            prefs.edit().putString("$profile:model", model().put("weights", weights).toString()).commit()
            assertEquals(listOf(above.url, pair.url, below.url), LocalRecommendations.feed(context, 0).map { it.url })
        }
        verify(0.4, 0.1)
        verify(4.0, 0.5)
    }

    @Test
    fun spanishConnectingWordsDoNotCountAsASecondInterest() {
        val previous = NewPipe.getPreferredLocalization()
        try {
            NewPipe.setPreferredLocalization(Localization("es", "ES"))
            enable()
            search("cañón del colorado")
            assertEquals(context.getString(R.string.local_recommendations_reason_interest, "cañón"), LocalRecommendations.explanation(context, item("cañón del norte")))
            assertEquals(context.getString(R.string.local_recommendations_reason_pair, "cañón", "colorado"), LocalRecommendations.explanation(context, item("Cañón del Colorado")))
        } finally {
            NewPipe.setPreferredLocalization(previous)
        }
    }

    @Test
    fun trainedFeedLimitsUnfamiliarCatalogsWithoutChangingSearchOrAutoplay() {
        enable()
        val unknown = List(80) { item("clip$it").apply { uploaderUrl = "https://example.org/channel/unknown" } }
        val familiar = List(5) { item("lesson$it").apply { uploaderUrl = "https://example.org/channel/teacher" } }
        val all = unknown + familiar
        LocalRecommendations.observe(context, all)
        assertEquals(all.size, LocalRecommendations.feed(context, 0).size)
        LocalRecommendations.watched(context, info("watched lesson", "Teacher"), 45)
        val result = LocalRecommendations.feed(context, 0)
        assertEquals(familiar.map { it.url }, result.take(5).map { it.url })
        assertEquals(3, result.count { it.uploaderUrl == "https://example.org/channel/unknown" })
        assertEquals(all.size, LocalRecommendations.rank(context, all).size)
    }

    @Test
    fun channelPagesBypassPassiveObservation() {
        val fragment = org.schabi.newpipe.fragments.list.channel.ChannelTabFragment()
        val display = fragment.javaClass.getDeclaredMethod("getDisplayItems", List::class.java).apply { isAccessible = true }
        val page = List(200) { item("channel$it") }
        // No attached context is needed since passive observations are skipped entirely.
        assertTrue(display.invoke(fragment, page) === page)
    }

    @Test
    fun storageIsBoundedAndCorruptModelRecovers() {
        enable()
        repeat(4) { batch -> LocalRecommendations.observe(context, (0 until 100).map { item("video${batch * 100 + it}") }) }
        assertEquals(200, model().getJSONArray("candidates").length())
        repeat(12) { search((0..30).joinToString(" ") { index -> "term${it}word$index" }) }
        assertTrue(model().getJSONObject("weights").length() <= 200)
        prefs.edit().putString("$profile:model", "broken").commit()
        LocalRecommendations.observe(context, listOf(item("recovered")))
        assertEquals("recovered", LocalRecommendations.feed(context, 0).single().name)
    }

    @Test
    fun actualPlayingTimeAddsWeightButPauseAndProfileSwitchDoNot() {
        enable()
        val tracker = RecommendationWatchTracker(context)
        try {
            tracker.start(info("astronomy"))
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            val initial = model().getJSONObject("weights").getDouble("0:astronomy")
            tracker.update(true)
            repeat(40) {
                SystemClock.sleep(500)
                tracker.update(true)
            }
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            val played = model().getJSONObject("weights").getDouble("0:astronomy")
            assertTrue(played > initial)
            tracker.update(false)
            repeat(10) {
                SystemClock.sleep(1000)
                tracker.update(false)
            }
            assertEquals(played, model().getJSONObject("weights").getDouble("0:astronomy"), 0.0)
            val other = ProfileManager.createProfile(context, "Other")!!
            ProfileManager.setActiveProfile(context, other.id)
            enable()
            repeat(20) {
                SystemClock.sleep(1000)
                tracker.update(true)
            }
            assertFalse(prefs.contains("$profile:model"))
        } finally {
            tracker.close()
        }
    }

    @Test
    fun likesAreBoundedAndChannelAffinityImprovesRelatedRecommendations() {
        enable()
        val preferred = item("another astronomy video").apply {
            uploaderName = "Preferred channel"
            uploaderUrl = "https://example.org/channel/preferred-channel"
        }
        val other = item("another astronomy topic").apply {
            uploaderName = "Other channel"
            uploaderUrl = "https://example.org/channel/other"
        }
        LocalRecommendations.observe(context, listOf(other, preferred))
        LocalRecommendations.watched(
            context,
            info("watched astronomy", "Preferred channel", 50_000, 1_000_000),
            45
        )

        assertEquals(preferred, LocalRecommendations.rank(context, listOf(other, preferred)).first())
        assertTrue(LocalRecommendations.qualityBoost(50_000, 1_000_000) > 0.0)
        assertTrue(LocalRecommendations.qualityBoost(Long.MAX_VALUE, 1) <= 0.60)
        assertEquals(0.0, LocalRecommendations.qualityBoost(-1, 1_000), 0.0)
        assertTrue(LocalRecommendations.explanation(context, preferred).contains("Preferred channel"))
        assertTrue(LocalRecommendations.tasteSummary(context).channels.contains("Preferred channel"))
    }

    @Test
    fun explicitLocalLikesAreStrongAndReversible() {
        enable()
        val other = item("unrelated topic").apply {
            uploaderName = "Other channel"
            uploaderUrl = "https://example.org/channel/other"
        }
        val liked = item("gardening basics").apply {
            uploaderName = "Garden channel"
            uploaderUrl = "https://example.org/channel/garden-channel"
        }
        LocalRecommendations.observe(context, listOf(other, liked))
        val likedInfo = info("gardening basics", "Garden channel")

        LocalRecommendations.liked(context, likedInfo, true)
        assertEquals(liked, LocalRecommendations.rank(context, listOf(other, liked)).first())
        assertTrue(LocalRecommendations.tasteSummary(context).interests.contains("gardening"))

        LocalRecommendations.liked(context, likedInfo, false)
        assertEquals(other, LocalRecommendations.rank(context, listOf(other, liked)).first())
    }

    @Test
    fun syncingHomeTabsPreservesLocalForYouPosition() {
        val local = listOf(Tab.Type.RECOMMENDATIONS.tab, Tab.Type.FEED.tab)
        val synced = listOf(Tab.Type.SUBSCRIPTIONS.tab, Tab.Type.HISTORY.tab)
        assertEquals(listOf(Tab.RecommendationsTab.ID, Tab.SubscriptionsTab.ID, Tab.HistoryTab.ID), RecommendationHomeTabs.preserve(local, synced).map { it.tabId })
        assertEquals(synced, RecommendationHomeTabs.preserve(emptyList(), synced))
    }

    @Test
    fun forYouTabRoundTripsAndOpensTheLocalFeed() {
        val tab = Tab.from(Tab.RecommendationsTab.ID)!!
        assertTrue(tab.getFragment(context) is RecommendationsFragment)
        assertEquals(Tab.RecommendationsTab.ID, tab.tabId)
    }

    @Test
    fun playbackTimeCountsShortPlaysAndResumesWithoutCountingPausesTwice() {
        enable()
        val tracker = RecommendationWatchTracker(context)
        val storage = TastePlaybackTime.preferences(context)
        try {
            tracker.start(info("private-title"))
            tracker.update(true)
            SystemClock.sleep(3000)
            tracker.update(true)
            tracker.update(false)
            SystemClock.sleep(30000)
            tracker.update(true)
            SystemClock.sleep(2000)
            tracker.update(true)
            tracker.stop()
            assertTrue(RecommendationWorkDispatcher.awaitIdleForTesting())
            val data = JSONObject(storage.getString(profile, "{}").orEmpty())
            assertEquals(5000L, data.getLong("vod"))
            assertEquals(1L, data.getLong("vod-count"))
            assertEquals(5000L, data.getJSONObject("services").getLong("0"))
            val channelId = data.getJSONObject("channels").keys().next()
            assertEquals("Channel", data.getJSONObject("labels").getString(channelId))
            assertEquals(5000L, data.getJSONObject("channels").getLong(channelId))
            assertFalse(data.toString().contains("private-title"))
            assertFalse(data.toString().contains("https://"))
        } finally {
            tracker.close()
        }
    }

    @Test
    fun timeResetRejectsPendingSamplesAndLeavesTasteUnchanged() {
        enable()
        search("astronomy")
        val before = prefs.getString("$profile:model", null)
        val session = TastePlaybackTime.Session()
        val live = info("live")
        `when`(live.streamType).thenReturn(StreamType.LIVE_STREAM)
        val epoch = TastePlaybackTime.epoch(context, profile)
        val storage = TastePlaybackTime.preferences(context)
        TastePlaybackTime.record(context, profile, live, 9000, session, epoch, 100)
        TastePlaybackTime.record(context, profile, live, 6000, session, epoch, 100)
        val data = JSONObject(storage.getString(profile, "{}").orEmpty())
        assertEquals(15000L, data.getLong("live"))
        assertEquals(1L, data.getLong("live-count"))
        assertEquals(5000L, TastePlaybackTime.averageDaily(15000, 100, 102))
        TastePlaybackTime.clear(context, profile)
        TastePlaybackTime.record(context, profile, live, 1000, session, epoch, 101)
        assertFalse(storage.contains(profile))
        assertEquals(before, prefs.getString("$profile:model", null))
    }

    @Test
    fun playbackTimeRequiresTheActivePublicProfileAndLearningConsent() {
        val owner = profile
        val storage = TastePlaybackTime.preferences(context)
        val value = info("lesson")
        val session = TastePlaybackTime.Session()
        fun record() = TastePlaybackTime.record(context, owner, value, 1000, session, TastePlaybackTime.epoch(context, owner), 10)

        record()
        assertFalse(storage.contains(owner))
        enable("paused" to true)
        record()
        assertFalse(storage.contains(owner))
        enable("paused" to false)
        IncognitoMode.setEnabled(context, true)
        record()
        assertFalse(storage.contains(owner))
        IncognitoMode.setEnabled(context, false)
        record()
        assertTrue(storage.contains(owner))
        val other = ProfileManager.createProfile(context, "Other")!!
        ProfileManager.setActiveProfile(context, other.id)
        enable()
        record()
        assertEquals("", TastePlaybackTime.summary(context, owner))
        assertFalse(storage.contains(other.id))
        assertEquals(1000L, JSONObject(storage.getString(owner, "{}").orEmpty()).getLong("vod"))
        ProfileManager.setActiveProfile(context, owner)
        LocalRecommendations.reset(context)
        assertFalse(storage.contains(owner))
    }

    private fun info(
        name: String,
        channel: String = "Channel",
        likes: Long = -1,
        views: Long = -1,
        metaInfo: List<MetaInfo> = emptyList()
    ): StreamInfo = mock(StreamInfo::class.java).also {
        `when`(it.serviceId).thenReturn(0)
        `when`(it.url).thenReturn("https://example.org/$name")
        `when`(it.name).thenReturn(name)
        `when`(it.uploaderName).thenReturn(channel)
        `when`(it.uploaderUrl).thenReturn("https://example.org/channel/${channel.lowercase().replace(' ', '-')}")
        `when`(it.likeCount).thenReturn(likes)
        `when`(it.viewCount).thenReturn(views)
        `when`(it.streamType).thenReturn(StreamType.VIDEO_STREAM)
        `when`(it.metaInfo).thenReturn(metaInfo)
    }
}
