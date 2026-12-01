package org.schabi.newpipe.local.feed.service

import androidx.annotation.StringRes
import io.reactivex.rxjava3.core.Flowable
import io.reactivex.rxjava3.processors.BehaviorProcessor
import java.util.concurrent.ConcurrentHashMap
import org.schabi.newpipe.local.feed.FeedScope
import org.schabi.newpipe.local.feed.service.FeedEventManager.Event.IdleEvent
import org.schabi.newpipe.profiles.ProfileManager

object FeedEventManager {
    private data class Owner(val profileId: String, val scope: FeedScope)

    private val processors = ConcurrentHashMap<Owner, BehaviorProcessor<Event>>()

    @JvmOverloads
    fun postEvent(scope: FeedScope, event: Event, profileId: String = ProfileManager.DEFAULT_PROFILE_ID) {
        synchronized(processors) {
            processor(scope, profileId).onNext(event)
        }
    }

    @JvmOverloads
    fun events(scope: FeedScope, profileId: String = ProfileManager.DEFAULT_PROFILE_ID): Flowable<Event> {
        return processor(scope, profileId).hide()
    }

    @JvmOverloads
    fun reset(scope: FeedScope, profileId: String = ProfileManager.DEFAULT_PROFILE_ID) {
        postEvent(scope, IdleEvent, profileId)
    }

    /** Do not clear a newer refresh when a delayed observer consumes an old result. */
    @JvmOverloads
    fun reset(scope: FeedScope, consumedEvent: Event, profileId: String = ProfileManager.DEFAULT_PROFILE_ID) {
        synchronized(processors) {
            val processor = processor(scope, profileId)
            if (processor.value === consumedEvent) {
                processor.onNext(IdleEvent)
            }
        }
    }

    private fun processor(scope: FeedScope, profileId: String): BehaviorProcessor<Event> {
        return synchronized(processors) {
            processors.getOrPut(Owner(profileId, scope)) { BehaviorProcessor.createDefault(IdleEvent) }
        }
    }

    sealed class Event {
        data object IdleEvent : Event()
        data class ProgressEvent(
            val currentProgress: Int = -1,
            val maxProgress: Int = -1,
            @StringRes val progressMessage: Int = 0,
            val updateDescription: String = ""
        ) : Event() {
            constructor(@StringRes progressMessage: Int) : this(-1, -1, progressMessage)
        }

        data class SuccessResultEvent(val itemsErrors: List<Throwable> = emptyList()) : Event()
        data class ErrorResultEvent(val error: Throwable) : Event()
    }
}
