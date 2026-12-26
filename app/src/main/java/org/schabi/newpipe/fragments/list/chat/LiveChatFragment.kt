package org.schabi.newpipe.fragments.list.chat

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.graphics.text.LineBreaker
import android.os.Bundle
import android.os.SystemClock
import android.text.Layout
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.fragments.detail.ContentTextActions
import org.schabi.newpipe.fragments.detail.ContentTranslationDialog
import org.schabi.newpipe.player.LiveChatRecorder
import org.schabi.newpipe.player.LiveChatRecordingDialog
import org.schabi.newpipe.player.LiveChatRepository
import org.schabi.newpipe.player.LiveChatUnavailableException
import org.schabi.newpipe.profiles.ProfileManager
import org.schabi.newpipe.util.CommentTranslationProvider
import org.schabi.newpipe.util.ContentBlockingHelper
import org.schabi.newpipe.util.RealtimeTranslationSession
import org.schabi.newpipe.util.external_communication.ShareUtils

/** Read-only live chat. No requests while this tab is hidden or the app is backgrounded. */
class LiveChatFragment : Fragment() {
    internal var recordingController = LiveChatRecorder.controller
    internal var messageSource: (Int, String) -> Flow<Result<List<BulletCommentsInfoItem>>> = LiveChatRepository::messages
    internal var retrySource: (Int, String) -> Unit = LiveChatRepository::retry
    private var collection: Job? = null
    private var overlayChosen = false
    private val modeListener = SharedPreferences.OnSharedPreferenceChangeListener { preferences, key ->
        if (context?.getString(R.string.danmaku_enabled_key) == key) {
            view?.post {
                overlayChosen = preferences.getBoolean(key, false)
                if (overlayChosen) {
                    stop()
                    renderState(ChatState.OVERLAY)
                } else {
                    startIfVisible()
                }
            }
        }
    }
    private val visibilityListener = ViewTreeObserver.OnGlobalLayoutListener {
        if (view?.isShown == true) startIfVisible() else stop()
    }
    internal var translateMessage: (Fragment, String) -> Unit = ContentTranslationDialog::show
    private data class ChatRow(val author: String, val text: String) {
        override fun toString(): String = if (author.isEmpty()) text else "$author: $text"
    }

    internal var createRealtimeSession: (android.content.Context, Runnable) -> RealtimeTranslationSession =
        RealtimeTranslationSession::create
    private var realtimeSession: RealtimeTranslationSession? = null
    private var translationProfile: String? = null

    private val rows = ArrayList<ChatRow>()
    private var adapter: ArrayAdapter<ChatRow>? = null
    private var status: TextView? = null
    private var list: ListView? = null
    private var retryButton: Button? = null
    private var actionsPopup: PopupMenu? = null
    private var messagePopup: PopupMenu? = null

    private enum class ChatState { WAITING, LIVE, UNAVAILABLE, FAILED, OVERLAY }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = inflater.inflate(R.layout.live_chat_panel, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val source = requireArguments()
        val chatService = source.getInt(SERVICE)
        val chatUrl = source.getString(URL).orEmpty()
        status = view.findViewById(R.id.liveChatStatus)
        retryButton = view.findViewById(R.id.liveChatRetry)
        val captureButton = view.findViewById<MaterialButton>(R.id.liveChatCapture)
        val recordingStatus = view.findViewById<TextView>(R.id.liveChatRecordingStatus)
        val moreButton = view.findViewById<View>(R.id.liveChatMore)
        val popup = PopupMenu(ContextThemeWrapper(requireContext(), R.style.WizeStreamPopupMenu), moreButton, Gravity.END).apply {
            inflate(R.menu.live_chat_actions)
            if (CommentTranslationProvider.isAvailableOnPlatform()) {
                menu.add(0, R.id.live_chat_realtime_translation, 3, R.string.live_chat_realtime_translation)
                    .setCheckable(true)
            }
        }
        actionsPopup = popup
        fun updateButtons() {
            val phase = recordingController.stateFor(requireContext(), chatService, chatUrl)?.phase
            val hasSaved = LiveChatRecorder.hasSaved(requireContext(), chatService, chatUrl)
            val recording = phase == LiveChatRecorder.Phase.STARTING || phase == LiveChatRecorder.Phase.RECORDING
            val label = when (phase) {
                LiveChatRecorder.Phase.STARTING, LiveChatRecorder.Phase.RECORDING -> R.string.live_chat_capture_stop
                LiveChatRecorder.Phase.SAVING -> R.string.live_chat_capture_saving
                LiveChatRecorder.Phase.SAVE_FAILED -> R.string.live_chat_capture_retry_save
                LiveChatRecorder.Phase.LIMIT -> R.string.live_chat_capture_limit
                else -> if (hasSaved) R.string.live_chat_capture_resume else R.string.live_chat_capture_start
            }
            captureButton.contentDescription = getString(label)
            TooltipCompat.setTooltipText(captureButton, captureButton.contentDescription)
            captureButton.setIconResource(
                when {
                    recording -> R.drawable.ic_stop_chat_recording
                    phase == LiveChatRecorder.Phase.SAVE_FAILED -> R.drawable.ic_refresh
                    else -> R.drawable.ic_record_chat
                }
            )
            captureButton.isEnabled = phase != LiveChatRecorder.Phase.SAVING && phase != LiveChatRecorder.Phase.LIMIT
            recordingStatus.isVisible = recording || phase == LiveChatRecorder.Phase.SAVING ||
                phase == LiveChatRecorder.Phase.SAVE_FAILED || phase == LiveChatRecorder.Phase.LIMIT
            recordingStatus.setText(if (recording) R.string.live_chat_recording_active else label)
            popup.menu.findItem(R.id.liveChatSaved).setTitle(
                if (hasSaved) {
                    R.string.live_chat_saved_badge
                } else {
                    R.string.live_chat_saved_open
                }
            )
        }
        captureButton.setOnClickListener {
            val phase = recordingController.stateFor(requireContext(), chatService, chatUrl)?.phase
            val accepted = when (phase) {
                LiveChatRecorder.Phase.STARTING, LiveChatRecorder.Phase.RECORDING -> {
                    recordingController.stop(chatService, chatUrl)
                    true
                }

                LiveChatRecorder.Phase.SAVE_FAILED -> recordingController.retrySaving(requireContext(), chatService, chatUrl)

                LiveChatRecorder.Phase.SAVING, LiveChatRecorder.Phase.LIMIT -> true

                else -> recordingController.start(requireContext(), chatService, chatUrl)
            }
            if (!accepted) {
                android.widget.Toast.makeText(
                    requireContext(),
                    R.string.live_chat_capture_busy,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            updateButtons()
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.liveChatSaved -> LiveChatRecordingDialog.show(requireContext(), chatService, chatUrl)

                R.id.live_chat_realtime_translation -> {
                    val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
                    val enabled = !realtimeEnabled()
                    prefs.edit().putBoolean(REALTIME_TRANSLATION_KEY, enabled).apply()
                    item.isChecked = enabled
                    configureTranslation()
                    if (enabled) offerRecentRows()
                    adapter?.notifyDataSetChanged()
                }

                R.id.liveChatDanmaku -> {
                    overlayChosen = true
                    stop()
                    PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
                        .putBoolean(getString(R.string.danmaku_enabled_key), true).apply()
                    renderState(ChatState.OVERLAY)
                }

                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        moreButton.setOnClickListener {
            updateButtons()
            popup.menu.findItem(R.id.liveChatDanmaku).isEnabled = !overlayChosen
            popup.menu.findItem(R.id.live_chat_realtime_translation)?.apply {
                isEnabled = !overlayChosen
                isChecked = realtimeEnabled()
            }
            popup.show()
        }
        TooltipCompat.setTooltipText(moreButton, getString(R.string.more_options))
        updateButtons()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                recordingController.state.collect {
                    updateButtons()
                    val failure = recordingController.stateFor(requireContext(), chatService, chatUrl)?.failure
                    val message = when (failure) {
                        LiveChatRecorder.Failure.READ -> R.string.live_chat_capture_read_failure
                        LiveChatRecorder.Failure.SAVE -> R.string.live_chat_capture_save_failure
                        LiveChatRecorder.Failure.SOURCE -> R.string.live_chat_capture_source_failure
                        null -> null
                    }
                    if (message != null) {
                        android.widget.Toast.makeText(requireContext(), message, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        PreferenceManager.getDefaultSharedPreferences(requireContext())
            .registerOnSharedPreferenceChangeListener(modeListener)
        view.viewTreeObserver.addOnGlobalLayoutListener(visibilityListener)
        list = view.findViewById<ListView>(R.id.liveChatMessages).also {
            adapter = object : ArrayAdapter<ChatRow>(requireContext(), android.R.layout.simple_list_item_1, rows) {
                // The compile-time integer constant has the same value on API 23–28.
                @SuppressLint("InlinedApi")
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val row = super.getView(position, convertView, parent) as TextView
                    row.setSingleLine(false)
                    row.setHorizontallyScrolling(false)
                    row.maxLines = Int.MAX_VALUE
                    row.ellipsize = null
                    // Allow line breaks inside a URL without inserting characters into
                    // the original message used for copy and translation.
                    row.breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
                    row.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
                    val message = getItem(position) ?: return row
                    val translated = realtimeSession?.displayText(message.text) ?: message.text
                    row.text = if (message.author.isEmpty()) translated else "${message.author}: $translated"
                    return row
                }
            }
            it.adapter = adapter
            it.setOnItemLongClickListener { _, row, position, _ ->
                val message = rows.getOrNull(position) ?: return@setOnItemLongClickListener false
                messagePopup?.dismiss()
                messagePopup = PopupMenu(ContextThemeWrapper(requireContext(), R.style.WizeStreamPopupMenu), row).apply {
                    menu.add(0, android.R.id.copy, 0, android.R.string.copy)
                    if (ContentTextActions.canTranslate(message.text, context)) {
                        menu.add(0, TRANSLATE_MESSAGE_ACTION, 1, R.string.comment_translate)
                    }
                    setOnMenuItemClickListener { item ->
                        if (!isAdded || this@LiveChatFragment.view == null) return@setOnMenuItemClickListener false
                        when (item.itemId) {
                            android.R.id.copy -> ShareUtils.copyToClipboard(requireContext(), message.toString())
                            TRANSLATE_MESSAGE_ACTION -> translateMessage(this@LiveChatFragment, message.text)
                            else -> return@setOnMenuItemClickListener false
                        }
                        true
                    }
                    show()
                }
                true
            }
        }
        view.findViewById<Button>(R.id.liveChatRetry).setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch {
                collection?.cancelAndJoin()
                collection = null
                overlayChosen = false
                val args = requireArguments()
                retrySource(args.getInt(SERVICE), args.getString(URL).orEmpty())
                startIfVisible()
            }
        }
        renderState(if (overlayChosen) ChatState.OVERLAY else ChatState.WAITING)
    }

    @Suppress("DEPRECATION")
    override fun setUserVisibleHint(visible: Boolean) {
        super.setUserVisibleHint(visible)
        if (visible) {
            startIfVisible()
        } else {
            stop()
        }
    }

    override fun onResume() {
        super.onResume()
        startIfVisible()
    }

    override fun onPause() {
        messagePopup?.dismiss()
        messagePopup = null
        stop()
        super.onPause()
    }

    @Suppress("DEPRECATION")
    private fun startIfVisible() {
        if (overlayChosen || !isResumed || !userVisibleHint || view?.isShown != true || collection != null) return
        PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
            .putBoolean(getString(R.string.danmaku_enabled_key), false).apply()
        renderState(ChatState.WAITING)
        configureTranslation()
        val args = requireArguments()
        collection = viewLifecycleOwner.lifecycleScope.launch {
            messageSource(args.getInt(SERVICE), args.getString(URL).orEmpty()).collect { result ->
                result.fold(
                    onSuccess = { messages ->
                        renderState(ChatState.LIVE)
                        append(messages)
                    },
                    onFailure = {
                        renderState(if (it is LiveChatUnavailableException) ChatState.UNAVAILABLE else ChatState.FAILED)
                    }
                )
            }
        }
    }

    private fun renderState(state: ChatState) {
        status?.setText(
            when (state) {
                ChatState.WAITING -> R.string.live_chat_waiting
                ChatState.LIVE -> R.string.live_chat_read_only
                ChatState.UNAVAILABLE -> R.string.live_chat_unavailable
                ChatState.FAILED -> R.string.live_chat_load_failed
                ChatState.OVERLAY -> R.string.live_chat_overlay_active
            }
        )
        retryButton?.apply {
            isVisible = state == ChatState.UNAVAILABLE || state == ChatState.FAILED || state == ChatState.OVERLAY
            setText(if (state == ChatState.OVERLAY) R.string.live_chat_use_list else R.string.retry)
        }
        actionsPopup?.menu?.findItem(R.id.liveChatDanmaku)?.isEnabled = state != ChatState.OVERLAY
    }

    private fun append(messages: List<BulletCommentsInfoItem>) {
        configureTranslation()
        if (messages.isEmpty()) return
        val accepted = ArrayDeque<ChatRow>()
        val follow = list?.let { it.lastVisiblePosition >= rows.lastIndex - 1 } ?: true
        val rules = ContentBlockingHelper.getRules(requireContext(), ContentBlockingHelper.Target.COMMENTS)
        messages.forEach { message ->
            val author = message.name.orEmpty().trim()
            val text = message.commentText.orEmpty().trim()
            val comment = CommentsInfoItem(message.serviceId, message.url.orEmpty(), text).apply {
                setCommentText(text)
                uploaderName = author
                likeCount = CommentsInfoItem.NO_LIKE_COUNT
            }
            if (text.isNotEmpty() && !rules.isBlocked(comment)) {
                val row = ChatRow(author, text)
                rows.add(row)
                if (realtimeSession != null) {
                    accepted.addLast(row)
                    if (accepted.size > RealtimeTranslationSession.MAX_PENDING) accepted.removeFirst()
                }
            }
        }
        while (rows.size > 200) rows.removeAt(0)
        val deadline = SystemClock.elapsedRealtime() + TRANSLATION_WAIT_MS
        accepted.forEach { realtimeSession?.offer(it.text, deadline) }
        adapter?.notifyDataSetChanged()
        if (follow && rows.isNotEmpty()) list?.setSelection(rows.lastIndex)
    }

    private fun realtimeEnabled(): Boolean = CommentTranslationProvider.isAvailableOnPlatform() &&
        PreferenceManager.getDefaultSharedPreferences(requireContext()).getBoolean(REALTIME_TRANSLATION_KEY, false)

    @Suppress("DEPRECATION")
    private fun configureTranslation() {
        val enabled = isResumed && userVisibleHint && !overlayChosen && view?.isShown == true && realtimeEnabled()
        val profile = if (enabled) ProfileManager.getActiveProfileId(requireContext()) else null
        if (translationProfile == profile && (realtimeSession != null) == enabled) return
        retireTranslation()
        if (enabled) {
            translationProfile = profile
            realtimeSession = createRealtimeSession(
                requireContext(),
                Runnable {
                    if (isResumed && view?.isShown == true &&
                        translationProfile == ProfileManager.getActiveProfileId(requireContext())
                    ) {
                        adapter?.notifyDataSetChanged()
                    }
                }
            )
        }
    }

    private fun offerRecentRows() {
        val deadline = SystemClock.elapsedRealtime() + TRANSLATION_WAIT_MS
        rows.takeLast(RealtimeTranslationSession.MAX_PENDING).forEach { realtimeSession?.offer(it.text, deadline) }
    }

    private fun retireTranslation() {
        val previous = realtimeSession
        realtimeSession = null
        translationProfile = null
        previous?.close()
        if (previous != null) adapter?.notifyDataSetChanged()
    }

    private fun stop() {
        retireTranslation()
        collection?.cancel()
        collection = null
        // A hidden or replaced chat must not retain a pending text action or translation.
        messagePopup?.dismiss()
        messagePopup = null
        ContentTranslationDialog.dismissForOwner(this)
    }

    override fun onDestroyView() {
        PreferenceManager.getDefaultSharedPreferences(requireContext())
            .unregisterOnSharedPreferenceChangeListener(modeListener)
        view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(visibilityListener)
        stop()
        adapter = null
        list = null
        status = null
        retryButton = null
        actionsPopup?.dismiss()
        actionsPopup = null
        messagePopup?.dismiss()
        messagePopup = null
        rows.clear()
        super.onDestroyView()
    }

    /** Identifies the extractor stream for reuse when the detail panel switches videos. */
    fun matchesSource(serviceId: Int, url: String): Boolean = arguments?.let {
        it.getInt(SERVICE) == serviceId && it.getString(URL) == url
    } == true

    companion object {
        internal const val TRANSLATE_MESSAGE_ACTION = 1
        private const val REALTIME_TRANSLATION_KEY = "live_chat_realtime_translation"
        private const val TRANSLATION_WAIT_MS = 4000L
        private const val SERVICE = "service"
        private const val URL = "url"

        @JvmStatic
        fun newInstance(serviceId: Int, url: String) = LiveChatFragment().apply {
            arguments = Bundle().apply {
                putInt(SERVICE, serviceId)
                putString(URL, url)
            }
        }
    }
}
