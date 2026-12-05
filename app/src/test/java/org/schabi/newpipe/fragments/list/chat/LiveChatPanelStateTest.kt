package org.schabi.newpipe.fragments.list.chat

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.disposables.Disposable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowPopupMenu
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem
import org.schabi.newpipe.player.LiveChatUnavailableException
import org.schabi.newpipe.util.RealtimeTranslationSession

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class LiveChatPanelStateTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var host: ActivityController<TestActivity>
    private lateinit var fragment: LiveChatFragment
    private lateinit var source: Channel<Result<List<BulletCommentsInfoItem>>>
    private var retries = 0

    @Before
    fun showChat() {
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        source = Channel(Channel.UNLIMITED)
        host = Robolectric.buildActivity(TestActivity::class.java).setup().visible()
        fragment = LiveChatFragment.newInstance(0, "https://example.com/live/panel").apply {
            messageSource = { _, _ -> source.receiveAsFlow() }
            retrySource = { _, _ -> retries++ }
        }
        host.get().supportFragmentManager.beginTransaction()
            .add(R.id.settings_fragment_holder, fragment).commitNow()
        idle()
    }

    @After
    fun closeChat() {
        host.pause().stop().destroy()
        source.close()
        idle()
    }

    @Test
    fun retryIsShownForFailuresAndHiddenAgainAfterSuccessfulMessages() {
        assertEquals(View.GONE, retry().visibility)
        send(Result.success(listOf(message("first"))))
        assertEquals(context.getString(R.string.live_chat_read_only), status().text)
        assertEquals(View.GONE, retry().visibility)

        send(Result.failure(IllegalStateException("Offline fixture")))
        assertEquals(View.VISIBLE, retry().visibility)
        assertEquals(context.getString(R.string.live_chat_load_failed), status().text)
        assertEquals(context.getString(R.string.retry), retry().text)
        retry().performClick()
        idle()
        assertEquals(1, retries)
        assertEquals(View.GONE, retry().visibility)

        send(Result.success(listOf(message("second"))))
        assertEquals(2, fragment.requireView().findViewById<ListView>(R.id.liveChatMessages).count)
        assertEquals(View.GONE, retry().visibility)
    }

    @Test
    fun knownUnavailableChatHasADifferentStatusFromARequestFailure() {
        send(Result.failure(LiveChatUnavailableException()))
        assertEquals(context.getString(R.string.live_chat_unavailable), status().text)
        assertEquals(View.VISIBLE, retry().visibility)

        send(Result.failure(java.io.IOException("Fixture connection failure")))
        assertEquals(context.getString(R.string.live_chat_load_failed), status().text)
        assertEquals(View.VISIBLE, retry().visibility)
    }

    @Test
    fun menuKeepsSavedChatAndDanmakuAvailableAndOffersReturnFromOverlay() {
        send(Result.success(listOf(message("fixture"))))
        fragment.requireView().findViewById<View>(R.id.liveChatMore).performClick()
        val popup = ShadowPopupMenu.getLatestPopupMenu()
        assertTrue(popup.menu.findItem(R.id.liveChatSaved).isEnabled)
        assertTrue(popup.menu.findItem(R.id.liveChatDanmaku).isEnabled)
        popup.menu.performIdentifierAction(R.id.liveChatDanmaku, 0)
        idle()

        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        assertTrue(preferences.getBoolean(context.getString(R.string.danmaku_enabled_key), false))
        assertEquals(context.getString(R.string.live_chat_overlay_active), status().text)
        assertEquals(View.VISIBLE, retry().visibility)
        assertEquals(context.getString(R.string.live_chat_use_list), retry().text)
        fragment.requireView().findViewById<View>(R.id.liveChatMore).performClick()
        assertFalse(ShadowPopupMenu.getLatestPopupMenu().menu.findItem(R.id.liveChatDanmaku).isEnabled)
        ShadowPopupMenu.getLatestPopupMenu().dismiss()

        retry().performClick()
        idle()
        assertFalse(preferences.getBoolean(context.getString(R.string.danmaku_enabled_key), true))
        send(Result.success(emptyList()))
        assertEquals(context.getString(R.string.live_chat_read_only), status().text)
        assertEquals(View.GONE, retry().visibility)
    }

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longChatRowsWrapWithoutEllipsizingUrls() {
        val body = "https://example.com/" + "longsegment".repeat(30)
        send(Result.success(listOf(message(body))))
        val list = fragment.requireView().findViewById<ListView>(R.id.liveChatMessages)
        val row = list.adapter.getView(0, null, list) as TextView
        row.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        assertEquals("Fixture: $body", row.text.toString())
        assertNull(row.ellipsize)
        assertTrue(row.maxLines > 1)
        assertTrue("The real text layout must wrap the long URL", row.lineCount > 1)
        val textLayout = requireNotNull(row.layout)
        assertEquals(row.text.length, textLayout.getLineEnd(textLayout.lineCount - 1))
    }

    @Test
    fun copyKeepsTheCompleteSelectedMessageWhenIncomingRowsReplaceIt() {
        val completeMessage = "A long chat message with a URL https://example.com/watch and several lines\n".repeat(8)
        send(Result.success(listOf(message(completeMessage))))
        val messages = fragment.requireView().findViewById<ListView>(R.id.liveChatMessages)
        messages.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        )
        messages.layout(0, 0, 400, 600)
        assertTrue(messages.onItemLongClickListener.onItemLongClick(messages, messages.getChildAt(0), 0, 0L))
        val popup = ShadowPopupMenu.getLatestPopupMenu()
        assertNull(popup.menu.findItem(LiveChatFragment.TRANSLATE_MESSAGE_ACTION))

        send(Result.success((1..201).map { message("New message $it") }))
        assertEquals(200, messages.count)
        assertTrue(popup.menu.performIdentifierAction(android.R.id.copy, 0))
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("Fixture: ${completeMessage.trim()}", clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    @Config(sdk = [35])
    fun translationKeepsTheSelectedBodyWithoutAuthorAfterTheChatRollsOver() {
        val original = "日本語のメッセージ"
        var selected: String? = null
        fragment.translateMessage = { _, text -> selected = text }
        send(Result.success(listOf(message(original))))
        val messages = fragment.requireView().findViewById<ListView>(R.id.liveChatMessages)
        messages.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        )
        messages.layout(0, 0, 400, 600)
        assertTrue(messages.onItemLongClickListener.onItemLongClick(messages, messages.getChildAt(0), 0, 0L))
        val popup = ShadowPopupMenu.getLatestPopupMenu()
        assertNull(selected)
        send(Result.success((1..201).map { message("New message $it") }))
        assertEquals(200, messages.count)
        assertTrue(popup.menu.performIdentifierAction(LiveChatFragment.TRANSLATE_MESSAGE_ACTION, 0))
        assertEquals(original, selected)
        assertEquals("Fixture: New message 2", messages.adapter.getItem(0).toString())
    }

    @Test
    @Config(sdk = [35])
    fun continuousTranslationIsOptInAndPreservesTheOriginalMessage() {
        val reads = mutableListOf<Pair<String, (String?) -> Unit>>()
        fragment.createRealtimeSession = { _, changed ->
            RealtimeTranslationSession(
                { text, result ->
                    reads.add(text to result)
                    Disposable.empty()
                },
                SystemClock::elapsedRealtime,
                { _, _ -> Disposable.empty() },
                { "en" },
                changed
            )
        }
        val original = "日本語"
        send(Result.success(listOf(message(original))))
        assertTrue(reads.isEmpty())
        fragment.requireView().findViewById<View>(R.id.liveChatMore).performClick()
        val menu = ShadowPopupMenu.getLatestPopupMenu().menu
        assertFalse(menu.findItem(R.id.live_chat_realtime_translation).isChecked)
        assertTrue(menu.performIdentifierAction(R.id.live_chat_realtime_translation, 0))
        assertEquals(original, reads.single().first)
        val messages = fragment.requireView().findViewById<ListView>(R.id.liveChatMessages)
        reads.single().second("Japanese")
        assertEquals("Fixture: Japanese", (messages.adapter.getView(0, null, messages) as TextView).text.toString())
        assertEquals("Fixture: $original", messages.adapter.getItem(0).toString())
        send(Result.success(listOf(message("another"))))
        val late = reads.last().second
        fragment.requireView().findViewById<View>(R.id.liveChatMore).performClick()
        assertTrue(ShadowPopupMenu.getLatestPopupMenu().menu.performIdentifierAction(R.id.live_chat_realtime_translation, 0))
        late("stale")
        assertEquals("Fixture: another", (messages.adapter.getView(1, null, messages) as TextView).text.toString())
    }

    private fun send(result: Result<List<BulletCommentsInfoItem>>) {
        assertTrue(source.trySend(result).isSuccess)
        idle()
    }

    private fun message(text: String) = BulletCommentsInfoItem(0, "https://example.com/live/panel", "Fixture").apply {
        commentText = text
    }

    private fun retry(): Button = fragment.requireView().findViewById(R.id.liveChatRetry)

    private fun status(): TextView = fragment.requireView().findViewById(R.id.liveChatStatus)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.LightTheme)
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = R.id.settings_fragment_holder })
        }
    }
}
