/* SPDX-License-Identifier: GPL-3.0-or-later */
package us.shandian.giga.service

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import androidx.preference.PreferenceManager
import java.io.IOException
import java.time.LocalTime
import javax.net.ssl.SSLException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.MockedStatic
import org.mockito.Mockito.doNothing
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import org.schabi.newpipe.download.schedule.DownloadWindow
import org.schabi.newpipe.network.VpnNetworkPolicy
import org.schabi.newpipe.network.VpnRequiredException
import org.schabi.newpipe.streams.io.StoredDirectoryHelper
import org.schabi.newpipe.streams.io.StoredFileHelper
import us.shandian.giga.get.DownloadMission
import us.shandian.giga.get.sqlite.FinishedMissionStore
import us.shandian.giga.postprocessing.Postprocessing

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class VpnDownloadLifecycleTest {
    @get:Rule val temporary = TemporaryFolder()

    private var blocked = false
    private lateinit var policy: MockedStatic<VpnNetworkPolicy>
    private val managers = mutableListOf<DownloadManager>()

    @Before
    fun setUp() {
        policy = mockStatic(VpnNetworkPolicy::class.java)
        val isBlocked = VpnNetworkPolicy::class.java.getMethod("isBlocked")
        policy.`when`<Boolean> { isBlocked.invoke(null) }.thenAnswer { blocked }
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit()
            .putBoolean(DownloadWindow.ENABLED, false).commit()
    }

    @After
    fun tearDown() {
        managers.forEach { manager ->
            ReflectionHelpers.getField<FinishedMissionStore>(manager, "mFinishedMissionStore").close()
        }
        policy.close()
    }

    @Test
    fun explicitResumeKeepsAnOrdinaryDownloadQueuedUntilVpnIsAvailable() {
        val fixture = fixture()
        val mission = fixture.mission().apply { enqueued = false }
        blocked = true

        fixture.manager.resumeMission(mission)

        assertTrue(mission.enqueued)
        assertFalse(mission.running)
        assertEquals(0, mission.starts)
        blocked = false
        fixture.manager.resumeMission(mission)
        assertTrue(mission.running)
        assertEquals(1, mission.starts)
    }

    @Test
    fun localInputsAndPendingPostprocessingStillStartWithoutVpn() {
        val fixture = fixture()
        blocked = true
        val local = fixture.mission(network = false)
        val postprocessing = fixture.mission(
            postprocessing = Postprocessing.getAlgorithm(Postprocessing.ALGORITHM_TTML_CONVERTER, null, null)
        ).apply { current = urls.size }
        assertFalse(postprocessing.isFinished)

        fixture.manager.resumeMission(local)
        fixture.manager.resumeMission(postprocessing)

        assertTrue(local.running)
        assertTrue(postprocessing.running)
        assertEquals(1, local.starts)
        assertEquals(1, postprocessing.starts)
    }

    @Test
    fun manualMeteredOverrideAndMissionUnmeteredRestrictionArePreserved() {
        val fixture = fixture()
        fixture.manager.mPrefMeteredDownloads = true
        fixture.manager.handleConnectivityState(DownloadManager.NetworkState.MeteredOperating, true)
        val ordinary = fixture.mission()
        val unmetered = fixture.mission().apply { requiresUnmeteredNetwork = true }

        fixture.manager.resumeMission(ordinary)
        fixture.manager.resumeMission(unmetered)

        assertTrue(ordinary.running)
        assertFalse(unmetered.running)
        assertTrue(unmetered.enqueued)
    }

    @Test
    fun scheduledWindowStillBlocksNetworkAndLocalMissions() {
        val fixture = fixture()
        val now = LocalTime.now()
        val minute = now.hour * 60 + now.minute
        PreferenceManager.getDefaultSharedPreferences(fixture.context).edit()
            .putBoolean(DownloadWindow.ENABLED, true)
            .putInt(DownloadWindow.START, (minute + 60) % 1440)
            .putInt(DownloadWindow.END, (minute + 120) % 1440).commit()
        val remote = fixture.mission()
        val local = fixture.mission(network = false)

        fixture.manager.resumeMission(remote)
        fixture.manager.resumeMission(local)

        assertFalse(remote.running)
        assertFalse(local.running)
        assertTrue(remote.enqueued)
        assertTrue(local.enqueued)
    }

    @Test
    fun workerPolicyFailureBeforeObserverPausesWithoutLosingQueueIntentOrReportingAnError() {
        val fixture = fixture()
        val mission = fixture.mission().apply { running = true }
        val failure = SSLException("The old response was cancelled").apply { initCause(VpnRequiredException()) }

        // Exercise the worker classifier too: ordinary SSL failures discard their cause.
        DownloadMission::class.java.getDeclaredMethod("notifyError", Exception::class.java).apply { isAccessible = true }.invoke(mission, failure)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(mission.running)
        assertTrue(mission.enqueued)
        assertEquals(DownloadMission.ERROR_NOTHING, mission.errCode)
        assertNull(mission.errObject)
        assertEquals(
            listOf(DownloadManagerService.MESSAGE_PAUSED, DownloadManagerService.MESSAGE_NETWORK_POLICY_PAUSED),
            fixture.events
        )
    }

    @Test
    fun latePolicyFailureDoesNotRequeueExplicitlyPausedOrDeletedMissions() {
        val fixture = fixture()
        val paused = fixture.mission().apply { enqueued = false }
        val deleted = fixture.mission().apply {
            enqueued = false
            this.deleted = true
        }

        paused.notifyError(DownloadMission.ERROR_UNKNOWN_EXCEPTION, VpnRequiredException())
        deleted.notifyError(DownloadMission.ERROR_UNKNOWN_EXCEPTION, VpnRequiredException())
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(paused.enqueued)
        assertFalse(deleted.enqueued)
        assertFalse(paused.running)
        assertFalse(deleted.running)
        assertEquals(listOf(DownloadManagerService.MESSAGE_NETWORK_POLICY_PAUSED), fixture.events)
    }

    @Test
    fun unrelatedWorkerFailureRetainsOrdinaryErrorBehavior() {
        val fixture = fixture()
        val mission = fixture.mission().apply { running = true }

        mission.notifyError(DownloadMission.ERROR_UNKNOWN_EXCEPTION, IOException("Transport failed"))
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(mission.running)
        assertFalse(mission.enqueued)
        assertEquals(DownloadMission.ERROR_UNKNOWN_EXCEPTION, mission.errCode)
        assertEquals(listOf(DownloadManagerService.MESSAGE_ERROR), fixture.events)
    }

    @Test
    fun unsupportedProxyKeepsQueueIntentWithoutAnAutomaticRetryLoop() {
        val fixture = fixture()
        fixture.manager.handleConnectivityState(DownloadManager.NetworkState.Operating, true)
        val mission = fixture.mission()
        fixture.manager.startMission(mission)
        assertEquals(1, mission.starts)

        mission.notifyError(
            DownloadMission.ERROR_UNKNOWN_EXCEPTION,
            IOException("Request refused", VpnRequiredException(retryWithCurrentRoute = false))
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(mission.enqueued)
        assertFalse(mission.running)
        assertEquals(DownloadMission.ERROR_NOTHING, mission.errCode)
        assertEquals(listOf(DownloadManagerService.MESSAGE_PAUSED), fixture.events)
        assertEquals(1, mission.starts)
        // After correcting the proxy, an explicit Resume remains available.
        fixture.manager.resumeMission(mission)
        assertTrue(mission.running)
        assertEquals(2, mission.starts)
    }

    @Test
    fun serviceRechecksQueueWhenTheOldWorkerPausesAfterVpnReplacementWasObserved() {
        val fixture = fixture()
        val mission = fixture.mission()
        fixture.manager.handleConnectivityState(DownloadManager.NetworkState.Operating, true)
        fixture.manager.startMission(mission)
        assertEquals(1, mission.starts)
        // The new route is already usable, but its observer saw the old worker still running.
        assertTrue(fixture.manager.runMissions())
        assertEquals(1, mission.starts)
        mission.notifyError(DownloadMission.ERROR_UNKNOWN_EXCEPTION, VpnRequiredException())
        assertFalse(mission.running)

        val service = spy(Robolectric.buildService(DownloadManagerService::class.java).get())
        doNothing().`when`(service).updateForegroundState(true)
        val connectivity = fixture.context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        shadowOf(connectivity).setActiveNetworkInfo(
            org.robolectric.shadows.ShadowNetworkInfo.newInstance(
                android.net.NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_WIFI,
                0,
                true,
                true
            )
        )
        ReflectionHelpers.setField(service, "mManager", fixture.manager)
        ReflectionHelpers.setField(service, "mHandler", fixture.handler)
        ReflectionHelpers.setField(service, "mConnectivityManager", connectivity)
        val event = Message.obtain().apply {
            what = DownloadManagerService.MESSAGE_NETWORK_POLICY_PAUSED
            obj = mission
        }
        DownloadManagerService::class.java.getDeclaredMethod("handleMessage", Message::class.java).apply { isAccessible = true }.invoke(service, event)

        assertEquals(2, mission.starts)
        assertTrue(mission.running)
        assertTrue(mission.enqueued)
        verify(service, never()).notifyFailedDownload(mission)
    }

    private fun fixture(): Fixture {
        val context = RuntimeEnvironment.getApplication()
        val directory = StoredDirectoryHelper(context, Uri.fromFile(temporary.newFolder()), "video")
        val events = mutableListOf<Int>()
        val handler = Handler(Looper.getMainLooper()) {
            events += it.what
            true
        }
        val manager = DownloadManager(context, handler, directory, null).apply { mPrefQueueLimit = true }
        managers += manager
        return Fixture(context, directory, manager, handler, events)
    }

    private data class Fixture(
        val context: Application,
        val directory: StoredDirectoryHelper,
        val manager: DownloadManager,
        val handler: Handler,
        val events: MutableList<Int>
    ) {
        fun mission(network: Boolean = true, postprocessing: Postprocessing? = null): RecordingMission = RecordingMission(
            requireNotNull(directory.createFile("${System.nanoTime()}.mp4", "video/mp4")),
            network,
            postprocessing
        ).apply { mHandler = handler }
    }

    /** Real queue, pause, persistence and error handling; only actual transfer startup is bounded. */
    private class RecordingMission(storage: StoredFileHelper, private val network: Boolean, postprocessing: Postprocessing?) :
        DownloadMission(arrayOf("https://fixture.example/video"), storage, 'v', postprocessing) {
        var starts = 0
        override fun requiresNetwork(): Boolean = network
        override fun start() {
            starts++
            running = true
            errCode = ERROR_NOTHING
        }
    }
}
