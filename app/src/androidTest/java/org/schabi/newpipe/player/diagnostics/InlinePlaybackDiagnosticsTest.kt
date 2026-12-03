/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.player.diagnostics

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.TextUtils
import android.util.Base64
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.media3.common.Player as Media3Player
import androidx.media3.datasource.cache.SimpleCache
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.navigation.NavigationBarView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.fragments.detail.VideoDetailFragment
import org.schabi.newpipe.fragments.list.comments.CommentsFragment
import org.schabi.newpipe.player.helper.PlayerDataSource
import org.schabi.newpipe.player.helper.PlayerHolder
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.player.ui.MainPlayerUi
import org.schabi.newpipe.util.InfoCache
import org.schabi.newpipe.util.NavigationHelper

/** Real inline Details, service and decoder with cached metadata; not a network/device reproduction. */
@LargeTest
@RunWith(AndroidJUnit4::class)
class InlinePlaybackDiagnosticsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun populatedInlineDetailsRecordThirtySecondsAndCancelWhenTheViewLeaves() {
        assertTrue("Diagnostics must be available in the debug test target", InlinePlaybackDiagnostics.isAvailable())
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val overrides = mapOf(
            context.getString(R.string.start_main_player_fullscreen_key) to false,
            context.getString(R.string.use_external_video_player_key) to false,
            context.getString(R.string.autoplay_key) to context.getString(R.string.autoplay_always_key),
            context.getString(R.string.show_comments_key) to true,
            context.getString(R.string.show_dislike_key) to false,
            context.getString(R.string.pin_video_while_scrolling_key) to false,
            context.getString(R.string.enable_watch_history_key) to false,
            context.getString(R.string.enable_playback_resume_key) to false,
            context.getString(R.string.comment_archive_enabled_key) to false,
            context.getString(R.string.sponsor_block_enable_key) to false,
            context.getString(R.string.dearrow_enable_key) to false,
            context.getString(R.string.auto_queue_key) to false,
            "comment_sort_newest" to false,
            "github_star_prompt_completed" to true
        )
        // Selecting Comments also persists the selected tab, so restore that preference too.
        val previousPrefs = (overrides.keys + context.getString(R.string.stream_info_selected_tab_key))
            .associateWith { prefs.all[it] }
        val changelog = context.getSharedPreferences("changelog", Context.MODE_PRIVATE)
        val previousChangelog = mapOf("last_seen_release" to changelog.all["last_seen_release"])
        val cache = InfoCache.getInstance()
        val previousInfo = listOf(InfoCache.Type.STREAM, InfoCache.Type.COMMENTS)
            .associateWith { cache.getFromKey(SERVICE_ID, URL, it) }
        val previousMediaKeys = mediaCache()?.keys.orEmpty().toSet()
        val video = File.createTempFile("inline-diagnostics-", ".mp4", context.cacheDir)
        val reports = mutableListOf<File>()
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
            }
            restorePreferences(prefs, overrides)
            restorePreferences(changelog, mapOf("last_seen_release" to Int.MAX_VALUE))
            video.writeBytes(Base64.decode(instrumentation.context.assets.open("native-pip/portrait.mp4.base64").use { it.readBytes() }, Base64.DEFAULT))
            val info = streamInfo(video)
            cache.putInfo(SERVICE_ID, URL, info, InfoCache.Type.STREAM)
            cache.putInfo(SERVICE_ID, URL, commentsInfo(), InfoCache.Type.COMMENTS)
            onMain {
                InlinePlaybackDiagnostics.clear()
                PlayerHolder.getInstance().stopService()
            }
            val activityScenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
            scenario = activityScenario
            onActivity(activityScenario) { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            waitFor(activityScenario, "portrait orientation") { it.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
            onActivity(activityScenario) { NavigationHelper.playOnMainPlayer(it, SinglePlayQueue(info)) }
            waitFor(activityScenario, "real player and Details") { activity ->
                PlayerHolder.getInstance().player.orElse(null)?.getExoPlayer() != null && detail(activity)?.view != null
            }
            onActivity(activityScenario) { activity ->
                val engine = PlayerHolder.getInstance().player.get().exoPlayer
                engine.repeatMode = Media3Player.REPEAT_MODE_ONE
                engine.play()
                sheet(activity).state = BottomSheetBehavior.STATE_EXPANDED
            }
            waitFor(activityScenario, "Comments destination") { activity ->
                detail(activity)?.view?.findViewById<NavigationBarView>(R.id.detail_navigation)
                    ?.menu?.findItem(R.id.video_detail_navigation_comments)?.isVisible == true
            }
            onActivity(activityScenario) { activity ->
                detail(activity)!!.requireView().findViewById<NavigationBarView>(R.id.detail_navigation)
                    .selectedItemId = R.id.video_detail_navigation_comments
                detail(activity)!!.scrollToTop()
            }
            waitFor(activityScenario, "playing video, visible comments and long channel header", ::inlineDetailsState) { readyInlineDetails(it) }
            onActivity(activityScenario) { activity ->
                assertInlineDetails(activity)
                // Arm after the real view is already visible, exercising the registered sampler.
                assertTrue(InlinePlaybackDiagnostics.startCapture(activity))
            }
            val completed = awaitReport("completed", 45_000)
            saveReport("inline-details-completed", completed, reports)
            assertCompletedReport(completed, video)
            onActivity(activityScenario) { assertInlineDetails(it) }

            // A second capture must stop on lifecycle departure; it must not keep recording a
            // retained player in the background or silently resume the old trace afterward.
            onActivity(activityScenario) { assertTrue(InlinePlaybackDiagnostics.startCapture(it)) }
            awaitReport("capturing", 5_000)
            activityScenario.moveToState(Lifecycle.State.CREATED)
            val canceled = awaitReport("view_left", 5_000)
            saveReport("inline-details-view-left", canceled, reports)
            assertTrue(JSONObject(canceled).getLong("elapsedMs") < CAPTURE_MS)
            assertPrivateContentAbsent(canceled, video)
            activityScenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals("Returning to Details must not restart the canceled capture", canceled, InlinePlaybackDiagnostics.report())
            onMain { InlinePlaybackDiagnostics.clear() }
            assertNull(InlinePlaybackDiagnostics.report())
        } catch (error: Throwable) {
            // Preserve any partial report without replacing the original test failure.
            InlinePlaybackDiagnostics.report()?.let { report ->
                runCatching { saveReport("inline-details-failure", report, reports) }
            }
            throw error
        } finally {
            try {
                onMain {
                    InlinePlaybackDiagnostics.clear()
                    PlayerHolder.getInstance().stopService()
                }
            } finally {
                try {
                    scenario?.close()
                } finally {
                    previousInfo.forEach { (type, info) ->
                        if (info == null) cache.removeInfo(SERVICE_ID, URL, type) else cache.putInfo(SERVICE_ID, URL, info, type)
                    }
                    // Only remove bytes created for this fixture, leaving other playback caches.
                    mediaCache()?.let { media ->
                        media.keys.filter { it.startsWith("$SERVICE_ID $VIDEO_ID ") && it !in previousMediaKeys }
                            .forEach(media::removeResource)
                    }
                    restorePreferences(prefs, previousPrefs)
                    restorePreferences(changelog, previousChangelog)
                    video.delete()
                    reports.forEach(File::delete)
                }
            }
        }
    }

    private fun streamInfo(file: File) = StreamInfo(SERVICE_ID, URL, URL, StreamType.VIDEO_STREAM, VIDEO_ID, TITLE, 0).apply {
        duration = 8
        description = Description.EMPTY_DESCRIPTION
        // Empty artwork triggers the real YouTube thumbnail fallback even for cached metadata.
        thumbnailUrl = "android.resource://${context.packageName}/${R.drawable.placeholder_thumbnail_video}"
        uploaderName = CHANNEL
        uploaderUrl = ""
        uploaderSubscriberCount = 42
        viewCount = 123
        setSupportComments(true)
        setFetchSponsorBlockFinished(true)
        videoStreams = listOf(
            VideoStream.Builder().setId("inline-fixture")
                .setContent(file.toURI().toString(), true)
                .setIsVideoOnly(false)
                .setResolution("240p")
                .setMediaFormat(MediaFormat.MPEG_4)
                .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                .build()
        )
    }

    private fun commentsInfo(): CommentsInfo {
        val constructor = CommentsInfo::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType, ListLinkHandler::class.java, String::class.java)
            .apply { isAccessible = true }
        return constructor.newInstance(SERVICE_ID, ServiceList.YouTube.commentsLHFactory.fromUrl(URL), TITLE).apply {
            relatedItems = (0 until 12).map { index ->
                CommentsInfoItem(SERVICE_ID, URL, "Inline comment $index").apply {
                    commentId = "inline-fixture-$index"
                    setCommentText("$COMMENT $index")
                    uploaderName = "Private inline comment author"
                    uploaderUrl = ""
                    uploaderAvatarUrl = ""
                    textualUploadDate = "today"
                    likeCount = index
                }
            }
        }
    }

    private fun readyInlineDetails(activity: MainActivity): Boolean {
        val details = detail(activity) ?: return false
        val view = details.view ?: return false
        val player = PlayerHolder.getInstance().player.orElse(null) ?: return false
        val engine = player.getExoPlayer() ?: return false
        val ui = player.UIs().get(MainPlayerUi::class.java).orElse(null) ?: return false
        val counters = engine.videoDecoderCounters
        counters?.ensureUpdated()
        val channel = view.findViewById<TextView>(R.id.detail_sub_channel_text_view)
        val comments = details.childFragmentManager.fragments.filterIsInstance<CommentsFragment>().firstOrNull()
        val row = comments?.view?.findViewById<TextView>(R.id.itemCommentContentView)
        return activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
            sheet(activity).state == BottomSheetBehavior.STATE_EXPANDED && !ui.isFullscreen &&
            player.playQueue?.item?.url == URL && engine.isPlaying && (counters?.renderedOutputBufferCount ?: 0) > 0 &&
            channel?.text?.toString() == CHANNEL && visible(channel) &&
            // The real holder replaces long comments with a two-line substring plus ellipsis.
            row?.text?.startsWith(COMMENT_MARKER) == true && visible(row) &&
            view.findViewById<NavigationBarView>(R.id.detail_navigation).selectedItemId == R.id.video_detail_navigation_comments
    }

    private fun inlineDetailsState(activity: MainActivity): String {
        val details = detail(activity)
        val view = details?.view
        val player = PlayerHolder.getInstance().player.orElse(null)
        val engine = player?.getExoPlayer()
        val counters = engine?.videoDecoderCounters
        counters?.ensureUpdated()
        val channel = view?.findViewById<TextView>(R.id.detail_sub_channel_text_view)
        val comments = details?.childFragmentManager?.fragments?.filterIsInstance<CommentsFragment>().orEmpty()
        val commentsRoot = comments.firstOrNull()?.view
        val row = commentsRoot?.findViewById<TextView>(R.id.itemCommentContentView)
        val selectedTab = view?.findViewById<NavigationBarView>(R.id.detail_navigation)?.selectedItemId
        // Only fixed state names, booleans and measurements: never URLs, metadata or row text.
        return JSONObject()
            .put("portrait", activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
            .put("sheetState", sheet(activity).state)
            .put("fullscreen", player?.UIs()?.get(MainPlayerUi::class.java)?.orElse(null)?.isFullscreen ?: JSONObject.NULL)
            .put("queueMatches", player?.playQueue?.item?.url == URL)
            .put("currentItemMatches", player?.currentItem?.url == URL)
            .put("playbackState", engine?.playbackState ?: JSONObject.NULL)
            .put("playing", engine?.isPlaying == true)
            .put("repeatMode", engine?.repeatMode ?: JSONObject.NULL)
            .put("positionMs", engine?.currentPosition ?: JSONObject.NULL)
            .put("renderedFrames", counters?.renderedOutputBufferCount ?: JSONObject.NULL)
            .put("playerErrorCode", engine?.playerError?.errorCode ?: JSONObject.NULL)
            .put("commentsSelected", selectedTab == R.id.video_detail_navigation_comments)
            .put("commentsFragmentCount", comments.size)
            .put("commentsItemCount", commentsRoot?.findViewById<RecyclerView>(R.id.items_list)?.adapter?.itemCount ?: JSONObject.NULL)
            .put("details", viewState(view))
            .put("playerContainer", viewState(view?.findViewById(R.id.detail_thumbnail_root_layout)))
            .put("appBar", viewState(view?.findViewById(R.id.app_bar_layout)))
            .put("channel", viewState(channel).put("textMatches", channel?.text?.toString() == CHANNEL))
            .put("commentsRoot", viewState(commentsRoot))
            .put("commentRow", viewState(row).put("markerMatches", row?.text?.startsWith(COMMENT_MARKER) == true).put("textLength", row?.text?.length ?: 0))
            .toString()
    }

    private fun viewState(view: View?): JSONObject {
        val rect = Rect()
        val intersectsScreen = view?.getGlobalVisibleRect(rect) == true
        val origin = IntArray(2)
        view?.getLocationOnScreen(origin)
        return JSONObject()
            .put("present", view != null)
            .put("shown", view?.isShown == true)
            .put("visible", view?.isShown == true && intersectsScreen)
            .put("boundsPx", JSONArray(listOf(view?.left ?: 0, view?.top ?: 0, view?.right ?: 0, view?.bottom ?: 0)))
            .put("screenOriginPx", JSONArray(origin.toList()))
            .put("visibleBoundsPx", JSONArray(listOf(rect.left, rect.top, rect.right, rect.bottom)))
    }

    private fun assertInlineDetails(activity: MainActivity) {
        assertTrue("The fixture must exercise visible inline playback and populated Comments: ${inlineDetailsState(activity)}", readyInlineDetails(activity))
        val channel = detail(activity)!!.requireView().findViewById<TextView>(R.id.detail_sub_channel_text_view)
        assertTrue("The real channel header enables marquee selection", channel.isSelected)
        assertEquals(TextUtils.TruncateAt.MARQUEE, channel.ellipsize)
        assertTrue("The channel name must overflow its actual viewport", channel.paint.measureText(channel.text.toString()) > channel.width - channel.compoundPaddingLeft - channel.compoundPaddingRight)
    }

    private fun assertCompletedReport(raw: String, video: File) {
        val report = JSONObject(raw)
        assertEquals("inline-playback-performance", report.getString("diagnostic"))
        assertEquals("completed", report.getString("state"))
        assertEquals(CAPTURE_MS, report.getLong("durationMs"))
        assertEquals(CAPTURE_MS, report.getLong("elapsedMs"))
        val playback = report.getJSONArray("playback")
        assertTrue("Playback samples are bounded and span the capture", playback.length() in 2..30)
        val samples = (0 until playback.length()).map(playback::getJSONObject)
        assertTrue(samples.all { it.getBoolean("commentsVisible") })
        assertTrue(samples.any { it.getBoolean("playing") })
        assertTrue("The short looping fixture must advance playback", samples.map { it.getLong("positionMs") }.distinct().size > 1)
        val rendered = samples.map { it.getInt("renderedVideoFrames") }
        assertTrue("The real decoder must render more frames during capture", rendered.max() > rendered.min())
        val ui = report.getJSONArray("uiSeconds")
        assertTrue("UI buckets are bounded", ui.length() in 1..30)
        val seconds = (0 until ui.length()).map(ui::getJSONObject)
        assertTrue(seconds.sumOf { it.getInt("frameCallbacks") } > 0)
        assertTrue(seconds.sumOf { it.getInt("mainResponses") } > 0)
        assertTrue(report.getJSONArray("events").length() <= 120)
        assertTrue("The exported report stays small", raw.toByteArray(Charsets.UTF_8).size <= 64 * 1024)
        assertPrivateContentAbsent(raw, video)
    }

    private fun assertPrivateContentAbsent(raw: String, video: File) {
        val unescaped = raw.replace("\\/", "/")
        listOf(URL, VIDEO_ID, TITLE, CHANNEL, COMMENT_MARKER, COMMENT, "Private inline comment author", video.absolutePath, video.toURI().toString(), "youtube.com", "file:", "Authorization")
            .forEach { assertFalse("The report must exclude fixture identity and private content", unescaped.contains(it)) }
    }

    private fun awaitReport(expectedState: String, timeoutMs: Long): String {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var state: String? = null
        do {
            val report = InlinePlaybackDiagnostics.report()
            state = report?.let { JSONObject(it).getString("state") }
            if (state == expectedState) return report!!
            if (state != null && state != "armed" && state != "capturing") {
                throw AssertionError("Capture ended as $state while waiting for $expectedState")
            }
            Thread.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Timed out waiting for capture state $expectedState; last state=$state")
    }

    private fun saveReport(name: String, raw: String, reports: MutableList<File>) {
        val file = File.createTempFile("$name-", ".json", requireNotNull(context.getExternalFilesDir(null)))
        reports += file
        file.writeText(raw)
        // adb/CI cannot reliably read app-owned external files on every emulator API. Copy the
        // sanitized report with the shell identity before teardown, then verify the retained bytes.
        shell("mkdir", "-p", ARTIFACT_DIRECTORY)
        val target = "$ARTIFACT_DIRECTORY/$name.json"
        shell("cp", file.absolutePath, target)
        assertEquals("CI artifact copy must preserve the complete report", raw, shell("cat", target))
    }

    private fun shell(vararg arguments: String): String {
        // UiAutomation uses Runtime.exec(String), so shell quotes become literal characters.
        // These fixture commands use controlled paths; reject tokens that need shell parsing.
        require(arguments.isNotEmpty() && arguments.all { it.matches(Regex("[A-Za-z0-9_./-]+")) })
        return ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(arguments.joinToString(" ")))
            .use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun mediaCache(): SimpleCache? = PlayerDataSource::class.java.getDeclaredField("cache").apply { isAccessible = true }.get(null) as? SimpleCache

    private fun visible(view: View): Boolean = view.isShown && view.getGlobalVisibleRect(Rect())

    private fun detail(activity: MainActivity) = activity.supportFragmentManager.findFragmentById(R.id.fragment_player_holder) as? VideoDetailFragment

    private fun sheet(activity: MainActivity) = BottomSheetBehavior.from(activity.findViewById<View>(R.id.fragment_player_holder))

    private fun restorePreferences(preferences: SharedPreferences, values: Map<String, Any?>) {
        preferences.edit().apply {
            values.forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    else -> remove(key)
                }
            }
        }.commit()
    }

    private fun waitFor(scenario: ActivityScenario<MainActivity>, description: String, failureState: ((MainActivity) -> String)? = null, condition: (MainActivity) -> Boolean) {
        repeat(300) {
            var ready = false
            onActivity(scenario) { ready = condition(it) }
            if (ready) return
            Thread.sleep(50)
        }
        var state = ""
        if (failureState != null) onActivity(scenario) { state = "; state=${failureState(it)}" }
        throw AssertionError("Timed out waiting for $description$state")
    }

    private fun onActivity(scenario: ActivityScenario<MainActivity>, action: (MainActivity) -> Unit) = onMain { scenario.onActivity(action) }

    private fun onMain(action: () -> Unit) {
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable>()
        Handler(Looper.getMainLooper()).post {
            try {
                action()
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                done.countDown()
            }
        }
        assertTrue("Main-thread action timed out", done.await(10, TimeUnit.SECONDS))
        failure.get()?.let { throw it }
    }

    private companion object {
        const val SERVICE_ID = 0
        const val VIDEO_ID = "inline1858x"
        const val URL = "https://www.youtube.com/watch?v=$VIDEO_ID"
        const val TITLE = "Private inline diagnostics fixture title"
        const val CHANNEL = "Private inline channel name with enough words to keep the real long channel header scrolling across its narrow portrait viewport"
        const val COMMENT_MARKER = "Private inline fixture"
        const val COMMENT = "$COMMENT_MARKER comment remains visible beside the real playback diagnostics"
        const val CAPTURE_MS = 30_000L
        const val ARTIFACT_DIRECTORY = "/sdcard/Download/wizestream-playback-diagnostics"
    }
}
