/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread
import androidx.preference.PreferenceManager
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.local.history.IncognitoMode
import org.schabi.newpipe.network.SavedProxyActivation
import org.schabi.newpipe.network.VpnNetworkPolicy
import org.schabi.newpipe.profiles.ProfileManager

/**
 * Host-side installed package connection. No fallback to the in-process loader.
 * Used by the opt-in isolated browser. Callers need independently approved origins.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal class PluginSandboxHostSession private constructor(
    private val app: Context,
    private val identity: PluginSandboxBrokerPolicy.Identity,
    private val policy: PluginSandboxBrokerPolicy,
    serviceId: Int
) : AutoCloseable {
    private val transactions = PluginSandboxCalls()
    private val closed = AtomicBoolean()
    internal val isClosed: Boolean get() = closed.get()
    private val bound = AtomicBoolean()
    private val connected = CountDownLatch(1)
    private val remote = AtomicReference<IBinder?>()
    private val broker = AtomicReference<PluginSandboxNetworkChannel?>()
    private val mediaExchange = AtomicReference<PluginSandboxNetworkExchange?>()
    private val grantWatch = AtomicReference<AutoCloseable?>()
    private val listenerLock = Any()
    private val extractorIds = AtomicLong()
    private val protocol = AtomicLong()
    val listing = PluginSandboxListingSession(serviceId, ::isCurrent, ::extract)
    val streams = PluginSandboxStreamSession(serviceId, ::isCurrent, ::extract, ::playback)
    private val ledger = PluginSandboxRequestLedger(identity.generation, policy, SystemClock::elapsedRealtime, maxInFlight = 1)
    private val preferences = PreferenceManager.getDefaultSharedPreferences(app)
    private val installedState = app.getSharedPreferences("plugins", Context.MODE_PRIVATE)
    private val savedProxyState = app.getSharedPreferences("saved_proxy_activation", Context.MODE_PRIVATE)
    private val pluginPreferences = app.getSharedPreferences(
        AndroidPluginPreferences.fileName(identity.pluginId, identity.profileId),
        Context.MODE_PRIVATE
    )
    private val routeKeys = setOf(
        ProfileManager.ACTIVE_PROFILE_ID_PREFERENCE_KEY,
        IncognitoMode.KEY,
        app.getString(R.string.plugins_enabled_key),
        app.getString(R.string.proxy_mode_key),
        app.getString(R.string.proxy_host_key),
        app.getString(R.string.proxy_port_key),
        app.getString(R.string.proxy_username_key),
        VpnNetworkPolicy.PREFERENCE
    )
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in routeKeys) close()
    }
    private val installedListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> close() }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!closed.get()) remote.set(binder)
            connected.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) = close()
        override fun onBindingDied(name: ComponentName) = close()
        override fun onNullBinding(name: ComponentName) = close()
    }

    @WorkerThread
    private fun start(
        input: PluginSandboxInstalledInput,
        preferenceValues: Map<String, String?>,
        credential: PluginSandboxLoginCredential?,
        grants: PluginSandboxGrantStore,
        authorization: PluginSandboxGrantStore.Authorization
    ) {
        requireWorker()
        synchronized(listenerLock) {
            checkCurrent()
            preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
            installedState.registerOnSharedPreferenceChangeListener(installedListener)
            savedProxyState.registerOnSharedPreferenceChangeListener(installedListener)
            pluginPreferences.registerOnSharedPreferenceChangeListener(installedListener)
            grantWatch.set(grants.observeRetirement(authorization, ::close))
            // Registration may synchronously discover a retired grant.
            if (closed.get()) grantWatch.getAndSet(null)?.close()
        }
        checkCurrent()
        val accepted = app.bindIsolatedService(
            Intent(app, IsolatedPluginRuntimeService::class.java),
            Context.BIND_AUTO_CREATE,
            "plugin" + UUID.randomUUID().toString().replace("-", ""),
            app.mainExecutor,
            connection
        )
        if (!accepted) throw IOException("Unable to bind isolated plugin")
        bound.set(true)
        if (closed.get()) {
            unbind()
            throw IOException("Isolated plugin session retired")
        }
        if (!connected.await(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)) throw IOException("Isolated plugin bind timed out")
        val uid = transact(PluginSandboxSessionWire.TRANSACT_IDENTIFY, PluginSandboxSessionWire::writeIdentify) {
            PluginSandboxSessionWire.readIdentity(it)
        }
        require(uid != Process.myUid())
        val exchange = PluginSandboxNetworkExchange(policy, identity.generation, ::directRouteAllowed, login = credential)
        val channel = PluginSandboxNetworkChannel(identity.generation, uid, exchange)
        broker.set(channel)
        mediaExchange.set(exchange)
        if (closed.get()) {
            broker.getAndSet(null)?.close()
            mediaExchange.getAndSet(null)?.close()
            throw IOException("Isolated plugin session retired")
        }
        transact(PluginSandboxSessionWire.TRANSACT_PREPARE, {
            PluginSandboxSessionWire.writePrepare(
                it,
                PluginSandboxSessionWire.Prepare(
                    identity.generation,
                    PluginManager.serviceIdFor(input.manifest),
                    input.manifestText,
                    channel,
                    preferenceValues
                )
            )
        }) { Unit }
        PluginSandboxExecutableStaging.stage(app, input.dex.inputStream(), input.dex.size, input.digest).use { descriptor ->
            transact(PluginSandboxExecutableWire.TRANSACT_EXECUTABLE, {
                PluginSandboxExecutableWire.write(it, identity.generation, 1L, input.dex.size, input.digest, descriptor)
            }) { Unit }
        }
    }

    @WorkerThread
    fun query(operation: Int, value: String): List<PluginSandboxWire.Stream> {
        requireWorker()
        checkCurrent()
        check(protocol.compareAndSet(0, 1) || protocol.get() == 1L) { "Extractor protocol already selected" }
        val request = ledger.begin(operation, value) ?: throw IOException("Isolated plugin request unavailable")
        return try {
            val response = transact(PluginSandboxWire.TRANSACT_QUERY, {
                PluginSandboxWire.writeRequest(it, request)
            }) { PluginSandboxWire.readResponse(it, request) }
            if (!ledger.accept(response)) throw IOException("Isolated plugin response retired")
            response.streams
        } catch (error: Exception) {
            ledger.cancel(request)
            close()
            throw error
        }
    }

    /** Typed results are inert. A later media adapter must authorize each transport URL. */
    @Synchronized
    @WorkerThread
    fun extract(operation: PluginSandboxExtractorWire.Operation, value: String): PluginSandboxExtractorWire.Result {
        requireWorker()
        checkCurrent()
        check(protocol.compareAndSet(0, 2) || protocol.get() == 2L) { "Extractor protocol already selected" }
        val id = extractorIds.incrementAndGet()
        val request = PluginSandboxExtractorWire.Request(identity.generation, id, operation, value)
        return try {
            transact(PluginSandboxExtractorWire.TRANSACT_EXTRACT, {
                PluginSandboxExtractorWire.writeRequest(it, request)
            }) { PluginSandboxExtractorWire.readResult(it, request) }
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    /** The caller must keep this session alive until Media3 releases all its sources. */
    @WorkerThread
    fun playback(): PluginSandboxPlayback {
        requireWorker()
        checkCurrent()
        val exchange = mediaExchange.get() ?: throw IOException("Isolated plugin media session unavailable")
        return PluginSandboxPlayback(exchange.mediaFactory()) {
            policy.allowsNetwork("GET", it) && directRouteAllowed(URI(it))
        }
    }

    private fun directRouteAllowed(uri: URI): Boolean = isCurrent() && !VpnNetworkPolicy.isRequired() &&
        SavedProxyActivation.selectedId(app) == null &&
        runCatching { ProxySelector.getDefault()?.select(uri) == listOf(Proxy.NO_PROXY) }.getOrDefault(false)

    internal fun isCurrent(): Boolean = !closed.get() && policy.allowsResponse(identity.generation)

    private fun checkCurrent() {
        if (!isCurrent()) throw IOException("Isolated plugin session retired")
    }

    @WorkerThread
    private fun <T> transact(code: Int, write: (Parcel) -> Unit, read: (Parcel) -> T): T {
        requireWorker()
        checkCurrent()
        val binder = remote.get() ?: throw IOException("Isolated plugin disconnected")
        // Synchronous Binder transactions cannot reliably be interrupted. A fixed global
        // worker limit bounds stranded calls; timeout revokes the broker and unbinds the instance.
        return try {
            transactions.await(
                calls,
                CALL_TIMEOUT_SECONDS,
                Callable {
                    checkCurrent()
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    try {
                        write(data)
                        if (!binder.transact(code, data, reply, 0)) throw IOException("Isolated plugin transaction rejected")
                        reply.setDataPosition(0)
                        read(reply)
                    } finally {
                        data.recycle()
                        reply.recycle()
                    }
                }
            ).also { checkCurrent() }
        } catch (_: CancellationException) {
            close()
            throw IOException("Isolated plugin session retired")
        } catch (_: RejectedExecutionException) {
            close()
            throw IOException("Isolated plugin runtime busy")
        } catch (_: TimeoutException) {
            close()
            throw IOException("Isolated plugin transaction timed out")
        } catch (_: InterruptedException) {
            close()
            Thread.currentThread().interrupt()
            throw IOException("Isolated plugin request interrupted")
        } catch (_: ExecutionException) {
            close()
            throw IOException("Isolated plugin transaction failed")
        }
    }

    private fun unbind() {
        if (bound.compareAndSet(true, false)) runCatching { app.unbindService(connection) }
    }

    private val retirement = AtomicReference<(() -> Unit)?>(null)

    internal fun onRetirement(action: () -> Unit) {
        check(retirement.compareAndSet(null, action))
        if (closed.get()) retirement.getAndSet(null)?.invoke()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        transactions.retire()
        ledger.retire()
        broker.getAndSet(null)?.close()
        mediaExchange.getAndSet(null)?.close()
        remote.set(null)
        connected.countDown()
        synchronized(listenerLock) {
            grantWatch.getAndSet(null)?.close()
            preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
            installedState.unregisterOnSharedPreferenceChangeListener(installedListener)
            savedProxyState.unregisterOnSharedPreferenceChangeListener(installedListener)
            pluginPreferences.unregisterOnSharedPreferenceChangeListener(installedListener)
        }
        unbind()
        retirement.getAndSet(null)?.invoke()
    }

    companion object {
        private const val CALL_TIMEOUT_SECONDS = 12L
        private val generations = AtomicLong()
        private val calls = ThreadPoolExecutor(
            0,
            4,
            30L,
            TimeUnit.SECONDS,
            SynchronousQueue()
        ) { runnable -> Thread(runnable, "plugin-sandbox-host").apply { isDaemon = true } }

        private fun requireWorker() {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Isolated plugin calls require a worker thread" }
        }

        /** Only an exact verified package and active profile with explicit consent may open. */
        @WorkerThread
        fun open(context: Context, pluginId: String): PluginSandboxHostSession {
            requireWorker()
            val app = context.applicationContext
            val publicSession = IncognitoMode.capturePublicSession(app)
            require(publicSession >= 0L) { "Isolated plugin private execution is not qualified" }
            require(PluginManager.isEnabled(app) && PluginManager.canManage(app) && !PluginManager.isLoaded(pluginId))
            val installed = PluginManager.getInstalled(app).single { it.pluginId == pluginId }
            val profile = ProfileManager.getActiveProfileId(app)
            val selectedProxy = SavedProxyActivation.selectedId(app)
            val input = PluginSandboxInstalledInput.read(app, installed)
            val manifest = input.manifest
            val permissions = PluginSandboxPermissions.parse(manifest, input.manifestText)
            val grants = PluginSandboxGrantStore(app)
            val authorization = requireNotNull(grants.authorize(installed, profile, permissions)) { "Isolated plugin permissions not approved" }
            val grant = authorization.grant
            val pluginPreferences = app.getSharedPreferences(AndroidPluginPreferences.fileName(pluginId, profile), Context.MODE_PRIVATE)
            val values = PluginSandboxPermissions.snapshot(manifest, grant, pluginPreferences)
            val credential = PluginSandboxLoginCredential.capture(manifest, permissions, grant, pluginPreferences)
            fun credentialUnchanged(): Boolean {
                val current = PluginSandboxLoginCredential.capture(manifest, permissions, grant, pluginPreferences)
                return if (credential == null) current == null else credential.sameAs(current)
            }
            val generation = generations.incrementAndGet()
            val identity = PluginSandboxBrokerPolicy.Identity(pluginId, installed.sha256, profile, generation)
            fun current(): PluginSandboxBrokerPolicy.Identity? {
                if (!grants.isCurrent(authorization) || !IncognitoMode.isPublicSessionCurrent(app, publicSession) ||
                    !PluginManager.isEnabled(app) || !PluginManager.canManage(app) || PluginManager.isLoaded(pluginId) ||
                    ProfileManager.getActiveProfileId(app) != profile ||
                    SavedProxyActivation.selectedId(app) != selectedProxy ||
                    PluginManager.getInstalled(app).singleOrNull { it.pluginId == pluginId } != installed ||
                    PluginManager.trustedPublisher(app, pluginId) != installed.publicKey ||
                    grants.read(installed, profile, permissions) != grant ||
                    PluginSandboxPermissions.snapshot(manifest, grant, pluginPreferences) != values ||
                    !credentialUnchanged() || !grants.isCurrent(authorization)
                ) {
                    return null
                }
                return identity
            }
            val policy = PluginSandboxBrokerPolicy(identity, permissions.preferences, grant.preferences, grant.origins, ::current)
            val session = PluginSandboxHostSession(app, identity, policy, PluginManager.serviceIdFor(manifest))
            try {
                require(ServiceList.getById(PluginManager.serviceIdFor(input.manifest)) == null)
                session.start(input, values, credential, grants, authorization)
                return session
            } catch (error: Exception) {
                session.close()
                if (error is InterruptedException) Thread.currentThread().interrupt()
                throw error
            }
        }
    }
}
