package org.schabi.newpipe.profiles

import android.content.Context
import androidx.preference.PreferenceManager
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.learning.LearningReminders
import org.schabi.newpipe.local.bookmark.PlaylistCategories
import org.schabi.newpipe.local.feed.notifications.StickyNotificationCoordinator

object ProfileDeletionManager {
    private val cleanupLock = Any()

    // Delete only data that has become profile-scoped so later phases can extend cleanup safely.
    @JvmStatic
    fun deleteProfile(context: Context, profileId: String): Completable {
        if (!ProfileManager.canDeleteProfile(context, profileId)) {
            return Completable.error(
                IllegalArgumentException("Choose another default profile before deleting this profile")
            )
        }

        val appContext = context.applicationContext
        return Completable.fromAction {
            synchronized(cleanupLock) {
                val finishDeletion = checkNotNull(ProfileManager.prepareProfileDeletion(appContext, profileId, trackCleanup = true))
                // Preserve the existing failure contract: archive and Room failures before the
                // tombstone leave the profile live and available for an explicit retry.
                org.schabi.newpipe.local.feed.archive.forgetProfileFeedArchive(appContext, profileId)
                val database = NewPipeDatabase.getInstance(appContext)
                database.runInTransaction {
                    deleteProfileRows(database, profileId)
                    // Publish the local tombstone and cleanup marker before committing Room.
                    check(finishDeletion()) { "Profile metadata no longer exists" }
                }
                finishRemainingCleanup(appContext, database, profileId)
            }
        }.subscribeOn(Schedulers.io())
    }

    /** Repeat only already-committed local removals; no remote record deletion is generated. */
    internal fun resumePending(context: Context): Completable = Completable.fromAction {
        val appContext = context.applicationContext
        synchronized(cleanupLock) {
            for (profileId in ProfileManager.pendingLocalCleanups(appContext)) {
                ProfileManager.repeatDeletedProfileCleanup(appContext, profileId)
                val database = NewPipeDatabase.getInstance(appContext)
                database.runInTransaction { deleteProfileRows(database, profileId) }
                finishRemainingCleanup(appContext, database, profileId)
            }
        }
    }.subscribeOn(Schedulers.io())

    private fun deleteProfileRows(database: AppDatabase, profileId: String) {
        database.pendingStreamNotificationDAO().deleteProfile(profileId)
        database.savedSearchFeedDAO().deleteAllForProfile(profileId)
        database.playlistRemoteDAO().deleteAllForProfile(profileId)
        database.playlistDAO().deleteAllForProfile(profileId)
        database.streamHistoryDAO().deleteAllForProfile(profileId)
        database.streamStateDAO().deleteAllForProfile(profileId)
        org.schabi.newpipe.local.history.LiveResumeRepository.invalidate(profileId)
        database.liveResumeDAO().deleteAllForProfile(profileId)
        database.searchHistoryDAO().deleteAllForProfile(profileId)
        database.learningSessionDAO().deleteAllForProfile(profileId)
        database.feedGroupDAO().deleteAllForProfile(profileId)
        database.subscriptionDAO().deleteAllForProfile(profileId)
    }

    private fun finishRemainingCleanup(context: Context, database: AppDatabase, profileId: String) {
        check(PreferenceManager.getDefaultSharedPreferences(context).edit().remove(PlaylistCategories.preferenceKey(profileId)).commit()) {
            "Unable to clear deleted profile playlist categories"
        }
        org.schabi.newpipe.local.tv.TvPlaylistStore(context, profileId).delete()
        org.schabi.newpipe.local.radio.RadioStationStore(context, profileId).delete()
        org.schabi.newpipe.local.radio.RadioArtworkFiles(context, profileId).delete()
        org.schabi.newpipe.local.tags.TagIndexDatabase.forgetProfile(context, profileId)
        database.streamDAO().deleteOrphans()
        LearningReminders.cancelNotification(context, profileId)
        LearningReminders.initialize(context)
        StickyNotificationCoordinator.requestReconcile(context)
        ProfileManager.completeLocalCleanup(context, profileId)
    }
}
