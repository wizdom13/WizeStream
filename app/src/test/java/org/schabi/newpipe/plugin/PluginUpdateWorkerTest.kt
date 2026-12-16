/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.preference.PreferenceManager
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.WorkInfo
import androidx.work.impl.WorkManagerImpl
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.schabi.newpipe.error.CrashRecoveryManager
import org.schabi.newpipe.profiles.KidsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PluginUpdateWorkerTest {
    @Test
    fun periodicMetadataWorkUsesADayIntervalAndRequiresConnectivity() {
        val work = PluginUpdateWorker.periodicRequest().workSpec
        assertEquals(TimeUnit.HOURS.toMillis(24), work.intervalDuration)
        assertEquals(TimeUnit.HOURS.toMillis(24), work.initialDelay)
        assertEquals(NetworkType.CONNECTED, work.constraints.requiredNetworkType)
    }

    @Test
    fun malformedUpdateStateDoesNotCrashStartupOrReplacePersistedConsent() = withStartupState { context, manager ->
        val preferences = context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE)
        val malformed = "{broken"
        assertTrue(preferences.edit().putString("state", malformed).commit())

        PluginUpdateCoordinator.initialize(context)
        PluginUpdateCoordinator.onAppLaunch(context)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(malformed, preferences.getString("state", null))
        assertEquals("Cannot read plugin update state", PluginUpdateCoordinator.state(context).checkFailures["state"])
        assertFalse(PluginUpdateCoordinator.state(context).checking)
        assertTrue(Mockito.mockingDetails(manager).invocations.none { it.method.name.startsWith("enqueue") })
    }

    @Test
    fun safeModeStartupDoesNotScheduleOrConsumeAPendingManualCheck() = withStartupState { context, manager ->
        val requestId = UUID.randomUUID().toString()
        val store = PluginUpdateStore(context)
        store.write(PluginUpdateRecord(automaticChecks = true, manualCheckId = requestId))
        val preferences = context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE)
        val persisted = preferences.getString("state", null)
        assertTrue(CrashRecoveryManager.requestSafeMode(context))
        assertTrue(CrashRecoveryManager.prepareStartup(context))
        assertTrue(CrashRecoveryManager.isSafeModeActive(context))

        PluginUpdateCoordinator.initialize(context)
        PluginUpdateCoordinator.onAppLaunch(context)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(requestId, store.read().manualCheckId)
        assertEquals(persisted, preferences.getString("state", null))
        Mockito.verifyNoInteractions(manager)
    }

    @Test
    fun missingWorkWithoutAnInitialLiveDataEmissionIsScheduledOnce() = withQueuedCheck { _, work, _, id, requests ->
        assertEquals(id, requests.single().id)
        assertEquals(NetworkType.NOT_REQUIRED, requests.single().workSpec.constraints.requiredNetworkType)
        work.value = null
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, requests.size)
    }

    @Test
    fun asynchronousSchedulingFailureClearsTheQueuedRequestAndRemovesItsObserver() = withQueuedCheck { context, work, completion, requestId, requests ->
        assertEquals(requestId, requests.single().id)
        assertEquals(requestId.toString(), PluginUpdateStore(context).read().manualCheckId)
        assertTrue(PluginUpdateCoordinator.state(context).checking)
        assertTrue(work.hasObservers())

        completion.setException(IOException("Work database unavailable"))
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(PluginUpdateCoordinator.state(context).checking)
        assertNull(PluginUpdateStore(context).read().manualCheckId)
        assertEquals("Work database unavailable", PluginUpdateCoordinator.state(context).checkFailures["check"])
        assertFalse(work.hasObservers())
    }

    @Test
    fun replacingTheApplicationDetachesOldManualObserversAndIgnoresTheirLateFailures() = withQueuedCheck { context, work, completion, _, _ ->
        assertTrue(work.hasObservers())
        val replacement = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("replacement_$name", mode)
        }
        PluginUpdateStore(replacement).write(PluginUpdateRecord())
        assertFalse(PluginUpdateCoordinator.state(replacement).checking)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(work.hasObservers())

        completion.setException(IOException("Old application operation failed"))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(PluginUpdateCoordinator.state(replacement).checkFailures.isEmpty())
        assertFalse(PluginUpdateCoordinator.state(replacement).checking)
        assertNull(PluginUpdateStore(replacement).read().manualCheckId)
    }

    @SuppressLint("RestrictedApi") // Use the same delegate as the scheduling regressions below.
    private fun withStartupState(test: (Context, WorkManagerImpl) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val preferences = listOf(
            context.getSharedPreferences("plugin_updates", Context.MODE_PRIVATE),
            PreferenceManager.getDefaultSharedPreferences(context),
            context.getSharedPreferences("plugins", Context.MODE_PRIVATE),
            context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE),
            context.getSharedPreferences("crash_recovery_state", Context.MODE_PRIVATE)
        ).associateWith { it.all.toMap() }
        val manager = Mockito.mock(WorkManagerImpl::class.java)
        val previous = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(manager)
        try {
            preferences.keys.forEach { assertTrue(it.edit().clear().commit()) }
            KidsMode.lock()
            PluginManager.setEnabled(context, true)
            PluginUpdateCoordinator.state(context)
            shadowOf(Looper.getMainLooper()).idle()
            Mockito.clearInvocations(manager)
            test(context, manager)
        } finally {
            try {
                preferences.forEach { (preference, values) -> restorePreferences(preference, values) }
                shadowOf(Looper.getMainLooper()).idle()
                KidsMode.lock()
            } finally {
                WorkManagerImpl.setDelegate(previous)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun restorePreferences(preferences: SharedPreferences, values: Map<String, *>) {
        val editor = preferences.edit().clear()
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value as Set<String>)
            }
        }
        assertTrue(editor.commit())
    }

    @SuppressLint("RestrictedApi") // The established WorkManager delegate prevents real workers in these tests.
    private fun withQueuedCheck(test: (Context, MutableLiveData<WorkInfo?>, SettableFuture<Operation.State.SUCCESS>, UUID, List<OneTimeWorkRequest>) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val expectedId = UUID.randomUUID()
        PluginUpdateStore(context).write(PluginUpdateRecord(manualCheckId = expectedId.toString()))
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
        KidsMode.lock()
        PluginManager.setEnabled(context, true)
        val work = MutableLiveData<WorkInfo?>()
        val completion = SettableFuture.create<Operation.State.SUCCESS>()
        val operation = Mockito.mock(Operation::class.java)
        Mockito.`when`(operation.result).thenReturn(completion)
        val requests = mutableListOf<OneTimeWorkRequest>()
        val manager = Mockito.mock(WorkManagerImpl::class.java) { invocation ->
            when (invocation.method.name) {
                "getWorkInfoById" -> {
                    assertEquals(expectedId, invocation.arguments[0])
                    SettableFuture.create<WorkInfo?>().apply { set(null) }
                }

                "getWorkInfoByIdLiveData" -> {
                    assertEquals(expectedId, invocation.arguments[0])
                    work
                }

                "enqueueUniqueWork" -> {
                    assertEquals("plugin-update-manual-check-$expectedId", invocation.arguments[0])
                    assertEquals(ExistingWorkPolicy.KEEP, invocation.arguments[1])
                    when (val request = invocation.arguments[2]) {
                        is OneTimeWorkRequest -> requests += request
                        is List<*> -> requests += request.filterIsInstance<OneTimeWorkRequest>()
                        else -> error("Unexpected request argument")
                    }
                    operation
                }

                else -> Mockito.RETURNS_DEFAULTS.answer(invocation)
            }
        }
        val previous = WorkManagerImpl.getInstance()
        WorkManagerImpl.setDelegate(manager)
        try {
            val id = PluginUpdateCoordinator.checkNow(context)
            assertEquals(expectedId, id)
            assertEquals(id, PluginUpdateCoordinator.checkNow(context))
            assertTrue(PluginUpdateCoordinator.state(context).checking)
            shadowOf(Looper.getMainLooper()).idle()
            test(context, work, completion, id, requests)
        } finally {
            completion.setException(IOException("Test cleanup"))
            shadowOf(Looper.getMainLooper()).idle()
            PluginUpdateStore(context).write(PluginUpdateRecord())
            PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
            context.getSharedPreferences(KidsMode.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit()
            KidsMode.lock()
            WorkManagerImpl.setDelegate(previous)
        }
    }
}
