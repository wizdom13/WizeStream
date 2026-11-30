/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.fragments.detail

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.reactivex.rxjava3.core.Flowable
import java.util.IdentityHashMap
import java.util.LinkedList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.framework
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.FragmentVideoDetailBinding
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.player.Player
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.PlayQueueEvent
import org.schabi.newpipe.player.playqueue.SinglePlayQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w360dp-h800dp-port")
class DetailPlayQueueObserverTest {
    private lateinit var activityController: ActivityController<AppCompatActivity>
    private lateinit var activity: AppCompatActivity
    private lateinit var player: Player
    private var containerId = 0
    private val queues = mutableListOf<TrackedQueue>()
    private val stackField = VideoDetailFragment::class.java.getDeclaredField("stack").apply { isAccessible = true }
    private var previousStack: Any? = null

    @Before
    fun setUp() {
        previousStack = stackField.get(null)
        stackField.set(null, LinkedList<StackItem>())
        activityController = Robolectric.buildActivity(AppCompatActivity::class.java)
        activity = activityController.get()
        activity.setTheme(R.style.DarkTheme)
        activityController.setup()
        containerId = View.generateViewId()
        activity.setContentView(FrameLayout(activity).apply { id = containerId })
        player = mock(Player::class.java)
    }

    @After
    fun tearDown() {
        try {
            activityController.pause().stop().destroy()
            queues.forEach { it.queue.dispose() }
            drainEvents()
        } finally {
            stackField.set(null, previousStack)
            framework().clearInlineMocks()
        }
    }

    @Test
    fun rebindingTheSameQueueDoesNotDuplicateEventsButItsReplacementBusIsObserved() {
        val owner = Owner()
        val tracked = queue("retained")
        var updates = 0
        DetailPlayQueueObserver(owner, Runnable { updates++ }).use { observer ->
            observer.bind(tracked.queue)
            repeat(4) { observer.bind(tracked.queue) }
            assertEquals(1, tracked.subscriptions)
            assertEquals(1, tracked.active)
            assertEquals(1, updates) // The queue emits its initial state on subscription.

            tracked.queue.notifyChange()
            drainEvents()
            assertEquals(2, updates)

            // Reinitialization can reuse the queue object while replacing its message bus.
            tracked.queue.notifyChange()
            tracked.queue.init()
            observer.bind(tracked.queue)
            assertEquals(2, tracked.subscriptions)
            assertEquals(1, tracked.active)
            val afterRebind = updates
            drainEvents()
            assertEquals("A queued event from the previous bus is cancelled", afterRebind, updates)
            tracked.queue.notifyChange()
            drainEvents()
            assertEquals(afterRebind + 1, updates)
        }
        assertEquals(0, tracked.active)
    }

    @Test
    fun destroyedOwnersAndClosedRegistrationsCannotObserveOrDeliverPendingEvents() {
        val tracked = queue("background")
        val owner = Owner()
        var updates = 0
        val observer = DetailPlayQueueObserver(owner, Runnable { updates++ })
        observer.bind(tracked.queue)
        tracked.queue.notifyChange()
        owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        assertEquals(0, tracked.active)
        observer.close()
        observer.bind(tracked.queue)
        drainEvents()
        assertEquals(1, updates)

        DetailPlayQueueObserver(owner, Runnable { updates++ }).use { it.bind(tracked.queue) }
        assertEquals(1, tracked.subscriptions)
        assertEquals(0, tracked.active)
        assertEquals(1, updates)
    }

    @Test
    fun backgroundQueueSurvivesDetailViewRecreationWithoutRetainingItsOldObserver() {
        verifyRetainedPlayback(PlayerType.AUDIO)
    }

    @Test
    fun popupQueueSurvivesDetailViewRecreationWithoutRetainingItsOldObserver() {
        verifyRetainedPlayback(PlayerType.POPUP)
    }

    @Test
    fun fragmentQueueReplacementReleasesThePreviousSourceAndKeepsOverlayVisibilityCurrent() {
        val first = queue("first")
        val second = queue("second")
        `when`(player.playQueue).thenReturn(first.queue)
        val owner = detailViewOwner()
        activity.supportFragmentManager.beginTransaction().add(containerId, owner).commitNow()
        val binding = owner.bindings.single()
        repeat(3) { owner.detail.onQueueUpdate(first.queue) }
        assertEquals(1, first.active)
        assertEquals(1, first.subscriptions)

        first.queue.notifyChange() // Delivery is queued on Android's main thread.
        `when`(player.playQueue).thenReturn(second.queue)
        owner.detail.onQueueUpdate(second.queue)
        assertEquals(0, first.active)
        assertEquals(1, second.active)
        assertEquals(View.VISIBLE, binding.overlayPlayQueueButton.visibility)

        binding.overlayPlayQueueButton.visibility = View.INVISIBLE
        drainEvents()
        first.queue.notifyChange()
        drainEvents()
        assertEquals("Neither an already queued nor a later old-source event updates the view", View.INVISIBLE, binding.overlayPlayQueueButton.visibility)
        second.queue.notifyChange()
        drainEvents()
        assertEquals(View.VISIBLE, binding.overlayPlayQueueButton.visibility)
        second.queue.remove(0)
        drainEvents()
        assertEquals(View.GONE, binding.overlayPlayQueueButton.visibility)
    }

    private fun verifyRetainedPlayback(type: PlayerType) {
        val tracked = queue("playing")
        `when`(player.playerType).thenReturn(type)
        `when`(player.playQueue).thenReturn(tracked.queue)
        val owner = detailViewOwner()
        val manager = activity.supportFragmentManager
        manager.beginTransaction().add(containerId, owner).commitNow()

        repeat(3) {
            val binding = owner.bindings.last()
            repeat(3) { owner.detail.onQueueUpdate(tracked.queue) }
            assertEquals(1, tracked.active)
            assertEquals(it + 1, tracked.subscriptions)
            assertEquals(View.VISIBLE, binding.overlayPlayQueueButton.visibility)

            binding.overlayPlayQueueButton.visibility = View.INVISIBLE
            tracked.queue.notifyChange()
            // These transactions destroy/recreate the real Fragment view lifecycle, while the
            // actual queue and player stay alive. The detail's production callbacks are used.
            manager.beginTransaction().detach(owner).commitNow()
            assertEquals(0, tracked.active)
            assertFalse(tracked.queue.isDisposed)
            owner.detail.onQueueUpdate(tracked.queue)
            tracked.queue.notifyChange()
            drainEvents()
            assertEquals(View.INVISIBLE, binding.overlayPlayQueueButton.visibility)
            assertEquals(0, tracked.active)

            manager.beginTransaction().attach(owner).commitNow()
            assertEquals(1, tracked.active)
            assertEquals(View.VISIBLE, owner.bindings.last().overlayPlayQueueButton.visibility)
            tracked.queue.notifyChange()
            drainEvents()
            assertEquals(View.INVISIBLE, binding.overlayPlayQueueButton.visibility)
        }
        manager.beginTransaction().remove(owner).commitNow()
        assertEquals(0, tracked.active)
        assertFalse(tracked.queue.isDisposed)
    }

    private fun detailViewOwner() = DetailViewOwner().apply {
        detail = spy(VideoDetailFragment())
        val host = this@DetailPlayQueueObserverTest.activity
        doReturn(host).`when`(detail).requireContext()
        doReturn(host.resources).`when`(detail).resources
        field(detail, "activity", host)
        field(detail, "player", player)
        doAnswer { viewLifecycleOwner }.`when`(detail).viewLifecycleOwner
    }

    private fun queue(name: String) = TrackedQueue(name).also(queues::add)

    private fun drainEvents() = shadowOf(Looper.getMainLooper()).idle()

    private fun field(target: Any, name: String, value: Any?) {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            try {
                type.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        error("Missing field: $name")
    }

    class DetailViewOwner : Fragment() {
        lateinit var detail: VideoDetailFragment
        val bindings = mutableListOf<FragmentVideoDetailBinding>()

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = requireNotNull(detail.onCreateView(inflater, container, savedInstanceState)).also {
            bindings += FragmentVideoDetailBinding.bind(it)
        }

        override fun onDestroyView() {
            detail.onDestroyView()
            super.onDestroyView()
        }
    }

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.CREATED }
    }

    private class TrackedQueue(name: String) {
        val queue = spy(SinglePlayQueue(StreamInfoItem(0, "https://example.invalid/$name", name, StreamType.VIDEO_STREAM)))
        var subscriptions = 0
        var active = 0
        private val sources = IdentityHashMap<Flowable<PlayQueueEvent>, Flowable<PlayQueueEvent>>()

        init {
            queue.init()
            // Count real Rx subscriptions without replacing queue events or their main-thread
            // scheduling. Keep each wrapper stable, including across queue reinitialization.
            doAnswer { invocation ->
                @Suppress("UNCHECKED_CAST")
                val source = invocation.callRealMethod() as Flowable<PlayQueueEvent>?
                source?.let {
                    sources.getOrPut(it) {
                        it.doOnSubscribe {
                            subscriptions++
                            active++
                        }.doFinally { active-- }
                    }
                }
            }.`when`(queue).broadcastReceiver
        }
    }
}
