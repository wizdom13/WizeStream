/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.schabi.newpipe.plugin

import android.content.Context
import android.os.Build
import android.os.Parcel
import android.os.Process
import androidx.annotation.RequiresApi
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.PluginLoader
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginPreferences
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginContext
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/**
 * One executable generation per isolated service instance. This path is not yet selected by
 * PluginManager. Only a minimal stream DTO crosses the boundary; no plugin objects are unmarshaled.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal class PluginSandboxRuntimeDispatch(private val context: Context) : AutoCloseable {
    private var attempted = false
    private var consumed = false
    private var retired = false
    private var setup: PluginSandboxSessionWire.Prepare? = null
    private var manifest: PluginManifest? = null
    private var downloader: PluginSandboxSdkDownloader? = null
    private var service: StreamingService? = null
    private var lastQuery = 0L
    private var forwarding: PluginSandboxExtractorForwarding? = null

    @Synchronized
    fun hasAttempted(): Boolean = attempted

    @Synchronized
    fun prepare(request: PluginSandboxSessionWire.Prepare): Boolean {
        check(Process.isIsolated())
        if (attempted || retired) return false
        attempted = true
        val parsed = PluginManifest.parse(request.manifest)
        require(parsed.isApiCompatible && parsed.minAndroidSdk <= Build.VERSION.SDK_INT)
        require(parsed.entryClass.length in 1..512 && parsed.entryClass.none(Char::isISOControl))
        val permissions = PluginSandboxPermissions.parse(parsed, request.manifest)
        require(permissions.preferences.containsAll(request.preferences.keys))
        parsed.login?.key?.let { require(it !in request.preferences.keys) }
        setup = request
        manifest = parsed
        return true
    }

    @Synchronized
    fun load(data: Parcel): Boolean {
        check(Process.isIsolated())
        val request = setup ?: return false
        val parsed = manifest ?: return false
        if (consumed || retired) return false
        consumed = true
        val input = PluginSandboxExecutableWire.readAndVerify(data)
        require(input.generation == request.generation && input.id == 1L)
        val adapter = PluginSandboxSdkDownloader(PluginSandboxNetworkClient(request.broker, request.generation))
        downloader = adapter
        NewPipe.init(adapter)
        val loader = PluginSandboxInMemoryLoader.create(context, parsed, input.bytes)
        val prefs = object : PluginPreferences {
            private val values = parsed.settings.filter { it.key != parsed.login?.key }.associate {
                it.key to it.defaultValue
            } + request.preferences
            override fun getString(key: String): String? = values[key]
            override fun getBoolean(key: String): Boolean = values[key].equals("true", ignoreCase = true)
            override fun putString(key: String, value: String?) = throw UnsupportedOperationException("Isolated preferences are read-only")
            override fun putBoolean(key: String, value: Boolean) = throw UnsupportedOperationException("Isolated preferences are read-only")
            override fun addChangeListener(listener: PluginPreferences.ChangeListener) = Unit
        }
        val created = PluginLoader.createService(
            loader,
            parsed,
            request.serviceId,
            object : WizeStreamPluginContext {
                override fun getPluginId(): String = parsed.pluginId
                override fun getPreferences(): PluginPreferences = prefs
                override fun getHostVersionCode(): Int = BuildConfig.VERSION_CODE
                override fun getHostVersionName(): String = BuildConfig.VERSION_NAME
                override fun getProfileId(): String = "isolated-${request.generation}"
            }
        )
        check(created.javaClass.classLoader === loader)
        ServiceList.register(created)
        service = created
        forwarding = PluginSandboxExtractorForwarding(created)
        return true
    }

    @Synchronized
    fun query(request: PluginSandboxWire.Request): PluginSandboxWire.Response {
        check(Process.isIsolated() && !retired)
        val active = requireNotNull(service)
        val current = requireNotNull(setup)
        require(request.generation == current.generation && request.id > lastQuery)
        lastQuery = request.id
        val items = when (request.operation) {
            PluginSandboxWire.SEARCH -> {
                val extractor = active.getSearchExtractor(request.value)
                extractor.fetchPage()
                SearchInfo.getInfo(extractor).relatedItems.orEmpty()
                    .asSequence()
                    .filterIsInstance<StreamInfoItem>()
                    .take(8)
                    .map { PluginSandboxWire.Stream(it.url, it.name, it.duration) }
                    .toList()
            }

            PluginSandboxWire.STREAM -> {
                val info = StreamInfo.getInfo(active, request.value)
                listOf(PluginSandboxWire.Stream(info.url, info.name, info.duration))
            }

            else -> error("Unsupported isolated operation")
        }
        return PluginSandboxWire.Response(request.generation, request.id, request.operation, items)
    }

    @Synchronized
    fun extract(request: PluginSandboxExtractorWire.Request): PluginSandboxExtractorWire.Result {
        check(Process.isIsolated() && !retired)
        val current = requireNotNull(setup)
        require(request.generation == current.generation && request.id > lastQuery)
        lastQuery = request.id
        return requireNotNull(forwarding).extract(request)
    }

    @Synchronized
    override fun close() {
        retired = true
        forwarding?.close()
        forwarding = null
        service?.let { ServiceList.unregister(it.serviceId) }
        service = null
        downloader?.close()
        downloader = null
        setup = null
        manifest = null
    }
}
