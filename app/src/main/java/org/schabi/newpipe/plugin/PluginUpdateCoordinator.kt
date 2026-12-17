/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.preference.PreferenceManager
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.ExecutionException
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.error.CrashRecoveryManager
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginRepository

/** UI and lifecycle entry points. WorkManager owns all metadata and package network operations. */
object PluginUpdateCoordinator {
    private val lock = Any()
    private val updates = MutableLiveData<PluginUpdateState>()
    private var session: PluginUpdateSession? = null
    private var sessionContext: Context? = null
    private var preferencesListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val watchedManualChecks = mutableMapOf<String, ManualCheckWatch>()

    @Volatile private var notificationHook: ((Context, PluginUpdateState) -> Unit)? = null

    private fun session(context: Context): PluginUpdateSession = synchronized(lock) {
        val app = context.applicationContext
        if (sessionContext !== app) {
            preferencesListener?.let { listener ->
                sessionContext?.getSharedPreferences("plugins", Context.MODE_PRIVATE)?.unregisterOnSharedPreferenceChangeListener(listener)
                sessionContext?.let { PreferenceManager.getDefaultSharedPreferences(it).unregisterOnSharedPreferenceChangeListener(listener) }
            }
            preferencesListener = null
            val previousChecks = watchedManualChecks.values.toList()
            watchedManualChecks.clear()
            if (previousChecks.isNotEmpty()) {
                Handler(Looper.getMainLooper()).post { previousChecks.forEach { it.work.removeObserver(it.observer) } }
            }
            sessionContext = app
            session = PluginUpdateSession(PluginUpdateStore(app), AndroidBackend(app)) { refresh(app) }
        }
        session!!
    }

    @JvmStatic
    fun state(context: Context): PluginUpdateState = try {
        session(context).state()
    } catch (error: Exception) {
        Log.e("PluginUpdates", "Cannot read plugin update state", error)
        PluginUpdateState(checkFailures = mapOf("state" to PluginUpdateSession.describe(error)))
    }

    @JvmStatic
    fun observe(context: Context): LiveData<PluginUpdateState> = updates.also { refresh(context) }

    @JvmStatic
    fun refresh(context: Context) {
        val app = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // A newly started observer must not replay older offers over its fresh UI state.
            updates.value = state(app)
        } else {
            session(app)
            Handler(Looper.getMainLooper()).post {
                if (synchronized(lock) { sessionContext === app }) {
                    // Read when delivered, not before queuing: a later decision may already
                    // have changed the offers or accepted batch on the main thread.
                    updates.value = state(app)
                }
            }
        }
    }

    @JvmStatic
    fun initialize(context: Context) {
        if (CrashRecoveryManager.isSafeModeActive(context)) return
        val app = context.applicationContext
        session(app)
        synchronized(lock) {
            if (preferencesListener == null) {
                val handler = Handler(Looper.getMainLooper())
                val refresh = Runnable {
                    refresh(app)
                    schedule(app)
                }
                // Post outside PluginManager's mutation transaction: observers must never
                // acquire the coordinator lock while its installer lock is held on this thread.
                preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                    handler.removeCallbacks(refresh)
                    handler.post(refresh)
                }.also {
                    app.getSharedPreferences("plugins", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(it)
                    PreferenceManager.getDefaultSharedPreferences(app).registerOnSharedPreferenceChangeListener(it)
                }
            }
        }
        schedule(app)
        // Keep malformed accepted work intact and expose its read error through state().
        // A failed recovery read must not prevent the application from starting.
        runCatching { session(app).pendingManualCheck() }.getOrNull()?.let { watchManualCheck(app, it) }
        state(app).batch?.takeUnless { it.finished }?.let { PluginUpdateWorker.enqueueBatch(app, it.id) }
        refresh(app)
    }

    @JvmStatic
    fun onAppLaunch(context: Context) {
        if (CrashRecoveryManager.isSafeModeActive(context)) return
        initialize(context)
        if (runCatching { session(context).due() }.getOrDefault(false)) {
            PluginUpdateWorker.enqueueCheck(context.applicationContext, false)
        }
    }

    @JvmStatic
    fun isAutomaticChecksEnabled(context: Context): Boolean = runCatching { session(context).automaticChecksEnabled() }.getOrDefault(false)

    @JvmStatic
    fun setAutomaticChecksEnabled(context: Context, enabled: Boolean) {
        session(context).setAutomaticChecks(enabled)
        schedule(context.applicationContext)
        if (enabled && session(context).due()) PluginUpdateWorker.enqueueCheck(context.applicationContext, false)
        publish(context)
    }

    @JvmStatic
    fun checkNow(context: Context): UUID {
        if (!PluginManager.isEnabled(context) || !PluginManager.canManage(context)) throw PluginException("Plugin updates are not available")
        val id = session(context).requestManualCheck()
        watchManualCheck(context.applicationContext, id.toString())
        return id
    }

    @JvmStatic
    fun acceptUpdates(context: Context, offers: List<PluginUpdateOffer>): String {
        val id = session(context).accept(offers)
        // Persistence precedes scheduling, so initialize can recover after a process stops here.
        PluginUpdateWorker.enqueueBatch(context.applicationContext, id)
        publish(context)
        return id
    }

    @JvmStatic
    fun remindLater(context: Context, offers: List<PluginUpdateOffer>) {
        session(context).remindLater(offers)
        publish(context)
    }

    @JvmStatic
    fun stopRemainingUpdates(context: Context, batchId: String) {
        session(context).stopRemaining(batchId)
        publish(context)
    }

    @JvmStatic
    fun dismissBatch(context: Context, batchId: String) {
        session(context).dismissBatch(batchId)
        publish(context)
    }

    fun setNotificationHook(hook: ((Context, PluginUpdateState) -> Unit)?) {
        notificationHook = hook
    }

    internal fun check(context: Context, manual: Boolean, requestId: String, stopped: () -> Boolean): Boolean = try {
        session(context).check(manual, stopped)
    } finally {
        if (manual) session(context).completeManualCheck(requestId)
    }

    internal fun checkFailed(context: Context): Boolean = session(context).checkFailed()

    internal fun shouldRetryCheck(context: Context): Boolean = session(context).shouldRetryCheck()

    internal fun runBatch(context: Context, batchId: String, stopped: () -> Boolean, onProgress: (PluginUpdateState) -> Unit): Boolean = session(context).runBatch(batchId, stopped, onProgress)

    internal fun publish(context: Context) {
        val current = state(context)
        refresh(context)
        try {
            notificationHook?.invoke(context.applicationContext, current) ?: PluginUpdateNotifications.publish(context.applicationContext, current)
        } catch (error: Exception) {
            // Notification delivery is optional; a completed durable operation remains complete.
            Log.w("PluginUpdates", "Cannot publish plugin update notification", error)
        }
    }

    private fun schedule(context: Context) {
        if (isAutomaticChecksEnabled(context) && PluginManager.isEnabled(context) && PluginManager.canManage(context)) {
            PluginUpdateWorker.schedulePeriodic(context)
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(PluginUpdateWorker.PERIODIC_WORK)
            WorkManager.getInstance(context).cancelUniqueWork(PluginUpdateWorker.LAUNCH_WORK)
        }
    }

    /** Observe the actual durable request, including cancellation before doWork ever starts. */
    private fun watchManualCheck(context: Context, id: String) {
        val handler = Handler(Looper.getMainLooper())
        handler.post {
            val currentSession = synchronized(lock) {
                if (sessionContext !== context || id in watchedManualChecks) return@post
                session!!
            }
            val work = WorkManager.getInstance(context).getWorkInfoByIdLiveData(UUID.fromString(id))
            lateinit var watch: ManualCheckWatch
            fun isCurrent(): Boolean = synchronized(lock) { sessionContext === context && watchedManualChecks[id] === watch }
            fun remove() {
                work.removeObserver(watch.observer)
                synchronized(lock) { if (watchedManualChecks[id] === watch) watchedManualChecks.remove(id) }
            }
            fun failed(error: Exception) {
                try {
                    if (isCurrent()) currentSession.completeManualCheck(id, error)
                } finally {
                    remove()
                }
            }
            val observer = Observer<WorkInfo?> { info ->
                if (!isCurrent()) {
                    remove()
                } else if (currentSession.pendingManualCheck() != id || info?.state?.isFinished == true) {
                    currentSession.completeManualCheck(id)
                    remove()
                }
            }
            watch = ManualCheckWatch(work, observer)
            synchronized(lock) {
                if (sessionContext !== context || id in watchedManualChecks) return@post
                watchedManualChecks[id] = watch
            }
            work.observeForever(observer)
            if (!isCurrent()) return@post
            // A missing WorkSpec may never emit an initial null through LiveData.
            // Query explicitly so both fresh requests and interrupted scheduling recover.
            try {
                val lookup = WorkManager.getInstance(context).getWorkInfoById(UUID.fromString(id))
                lookup.addListener(
                    {
                        handler.post lookupResult@{
                            if (!isCurrent()) return@lookupResult
                            try {
                                val existing = lookup.get()
                                if (existing != null || currentSession.pendingManualCheck() != id) {
                                    observer.onChanged(existing)
                                    return@lookupResult
                                }
                                val completion = PluginUpdateWorker.enqueueCheck(context, true, UUID.fromString(id)).result
                                completion.addListener(
                                    {
                                        try {
                                            completion.get()
                                        } catch (error: Exception) {
                                            val cause = if (error is ExecutionException) error.cause as? Exception ?: error else error
                                            handler.post { failed(cause) }
                                        }
                                    },
                                    { it.run() }
                                )
                            } catch (error: Exception) {
                                failed(error)
                            }
                        }
                    },
                    { it.run() }
                )
            } catch (error: Exception) {
                failed(error)
            }
        }
    }

    private class ManualCheckWatch(val work: LiveData<WorkInfo?>, val observer: Observer<WorkInfo?>)

    private class AndroidBackend(private val context: Context) : PluginUpdateBackend {
        override val hostVersionCode: Int = BuildConfig.VERSION_CODE
        override val androidSdk: Int = Build.VERSION.SDK_INT
        override fun canManage(): Boolean = PluginManager.canManage(context)
        override fun pluginsEnabled(): Boolean = PluginManager.isEnabled(context)
        override fun installed(): List<PluginManager.InstalledPlugin> = PluginManager.getInstalled(context).also {
            PluginManager.getStateError()?.let { throw PluginException(it) }
        }
        override fun sources(installed: PluginManager.InstalledPlugin): List<ApprovedPluginUpdateSource> = PluginManager.getApprovedUpdateSources(context, installed)
        override fun approved(installed: PluginManager.InstalledPlugin, source: ApprovedPluginUpdateSource): Boolean = PluginManager.isUpdateSourceApproved(context, installed, source)
        override fun resolve(source: ApprovedPluginUpdateSource, beforeRequest: () -> Unit): List<PluginRepository> = PluginManager.resolveUpdateSource(context, source) {
            beforeRequest()
            PluginManager.fetchSourceText(it)
        }
        override fun install(offer: PluginUpdateOffer) = PluginManager.installUpdate(context, offer.installed, offer.source, offer.repositoryUrl, offer.entry)
        override fun restartRequired(): Boolean = PluginManager.isRestartRequired(context)
    }
}
