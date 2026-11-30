/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.local.subscription

import android.content.Context
import java.io.File
import java.util.concurrent.Callable
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.rss.RssEpisodeStorage
import org.schabi.newpipe.profiles.ProfileManager

/** Capture the destination before asynchronous work; a later profile switch cannot redirect writes. */
object PodcastEpisodeStorage {
    private val profileScope = ThreadLocal<String>()

    @Volatile private var application: Context? = null
    private var snapshotFiles: PodcastSnapshotFiles? = null
    private var snapshotRoot: File? = null

    @JvmStatic
    fun initialize(context: Context) {
        application = context.applicationContext
        RssEpisodeStorage.setFactory {
            val app = checkNotNull(application)
            files(app).capture(profileScope.get() ?: ProfileManager.getActiveProfileId(app))
        }
    }

    @JvmStatic
    fun <T> scopedCall(serviceId: Int, operation: Callable<T>): Callable<T> {
        if (serviceId != ServiceList.Podcasts.serviceId) return operation
        val app = application ?: return operation
        val profileId = profileScope.get() ?: ProfileManager.getActiveProfileId(app)
        return Callable { withProfile(profileId) { operation.call() } }
    }

    fun <T> withProfile(profileId: String, operation: () -> T): T {
        val previous = profileScope.get()
        profileScope.set(profileId)
        return try {
            operation()
        } finally {
            if (previous == null) profileScope.remove() else profileScope.set(previous)
        }
    }

    @JvmStatic
    fun forgetProfile(context: Context, profileId: String) = files(context).forgetProfile(profileId)

    @Synchronized
    internal fun files(context: Context): PodcastSnapshotFiles {
        val app = context.applicationContext
        val root = File(app.filesDir, "podcast_episodes")
        if (snapshotFiles == null || snapshotRoot != root) {
            snapshotRoot = root
            snapshotFiles = PodcastSnapshotFiles(root) { ProfileManager.getProfile(app, it) != null }
        }
        return checkNotNull(snapshotFiles)
    }
}
