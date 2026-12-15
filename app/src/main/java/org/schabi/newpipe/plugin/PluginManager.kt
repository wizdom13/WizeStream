/* SPDX-License-Identifier: GPL-3.0-or-later
 * Adapted from PipePipeClient 43ef494c1a1792a774c223e1982ff1e794c49017.
 */
package org.schabi.newpipe.plugin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import androidx.preference.PreferenceManager
import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import dalvik.system.DexClassLoader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.CookieJar
import okhttp3.Request
import org.schabi.newpipe.App
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginLoader
import org.schabi.newpipe.extractor.plugin.PluginManifest
import org.schabi.newpipe.extractor.plugin.PluginPackage
import org.schabi.newpipe.extractor.plugin.PluginPreferences
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginApi
import org.schabi.newpipe.extractor.plugin.WizeStreamPluginContext
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.profiles.ProfileManager

/**
 * Device-wide verified plugin installation. Loaded code and its captured profile remain fixed
 * for one process; install, update, removal and profile changes require a process restart.
 */
object PluginManager {
    private const val TAG = "PluginManager"
    private const val STATE_FILE = "plugins"
    private const val KEY_INSTALLED = "installed"
    private const val KEY_REPOSITORIES = "repositories"
    private const val KEY_PUBLISHERS = "trusted_publishers"
    private const val MAX_PACKAGE_SIZE = PluginLocalSources.MAX_PACKAGE_BYTES
    private val mutationLock = Any()
    private val validPluginId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,199}")

    const val BUILTIN_REPOSITORY =
        "https://raw.githubusercontent.com/wizdom13/WizeStream-Plugins/main/index.json"
    const val AWESOME_REPOSITORY =
        "https://raw.githubusercontent.com/InfinityLoop1308/awesome-pipepipe-plugins/main/index.json"

    data class InstalledPlugin(
        val pluginId: String,
        val name: String,
        val versionCode: Int,
        val versionName: String,
        val publicKey: String,
        val repositoryUrl: String,
        val fileName: String,
        val author: String,
        val sha256: String,
        val signature: String,
        val host: String = "pipepipe"
    )

    private val loaded = ConcurrentHashMap<Int, PluginManifest>()
    private val isolated = ConcurrentHashMap<Int, PluginManifest>()
    private val loadedPackageHashes = ConcurrentHashMap<String, String>()
    private val icons = ConcurrentHashMap<Int, Bitmap>()
    private val classLoaders = CopyOnWriteArrayList<Pair<PluginManifest, ClassLoader>>()
    private val loadedFiles = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val loadErrors = ConcurrentHashMap<String, PluginLoadDiagnostics.Failure>()

    @Volatile private var installedStateError: String? = null

    @Volatile private var startupAttempted = false

    @get:JvmStatic
    @Volatile var loadedProfileId: String? = null
        private set

    private fun state(context: Context) = context.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE)
    private fun pluginDir(context: Context) = File(context.filesDir, "plugins")
    private fun codeCacheDir(context: Context, pluginId: String) = File(context.codeCacheDir, "plugins/$pluginId")
    private fun builtIns() = ServiceList.builtIn().associate { it.serviceId to it.serviceInfo.name }

    @JvmStatic
    fun isPlatformSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N

    @JvmStatic
    fun isEnabled(context: Context): Boolean = isPlatformSupported() &&
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(context.getString(R.string.plugins_enabled_key), false)

    @JvmStatic
    fun canManage(context: Context): Boolean = !KidsMode.requiresParentAccess(context)

    private fun requireManagementAccess(context: Context) {
        if (!canManage(context)) throw PluginException(context.getString(R.string.plugins_parent_access))
    }

    @JvmStatic
    fun setEnabled(context: Context, enabled: Boolean) = synchronized(mutationLock) {
        requireManagementAccess(context)
        if (enabled && !isPlatformSupported()) {
            throw PluginException(context.getString(R.string.plugins_android_version))
        }
        check(
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putBoolean(context.getString(R.string.plugins_enabled_key), enabled).commit()
        )
    }

    @JvmStatic
    fun requiresProfileRestart(context: Context): Boolean = PluginInstallPolicy.needsProfileRestart(
        loadedProfileId,
        ProfileManager.getActiveProfileId(context),
        loaded.isNotEmpty() || isolated.isNotEmpty()
    )

    fun isRestartRequired(context: Context): Boolean = requiresProfileRestart(context) ||
        (loaded.values + isolated.values).any { wantsIsolation(context, it.pluginId) != isolated.containsKey(serviceIdFor(it)) } ||
        PluginInstallPolicy.needsPackageRestart(
            isEnabled(context),
            getInstalled(context).associate { it.pluginId to it.sha256 },
            loadedPackageHashes
        )

    fun compatibilityError(entry: PluginRepository.Entry): String? = runCatching {
        PluginInstallPolicy.requireCompatible(entry, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
    }.exceptionOrNull()?.let { it.message ?: "Incompatible plugin" }

    @JvmStatic
    fun serviceIdFor(manifest: PluginManifest): Int = PluginInstallPolicy.serviceId(manifest.pluginId)

    @JvmStatic
    fun builtInServiceName(pluginId: String, name: String): String? = PluginInstallPolicy.builtInName(pluginId, name, builtIns())

    @JvmStatic
    @JvmOverloads
    fun getInstalled(context: Context = App.instance): List<InstalledPlugin> {
        return runCatching {
            val json = state(context).getString(KEY_INSTALLED, null) ?: "[]"
            val array = JsonParser.array().from(json)
            (0 until array.size).map { index ->
                val o = array.getObject(index)
                val id = o.getString("pluginId")
                val fileName = o.getString("fileName")
                require(
                    validPluginId.matches(id) && fileName.startsWith("$id-") &&
                        fileName.endsWith(".ppp") && !fileName.contains('/') && !fileName.contains('\\')
                )
                InstalledPlugin(
                    id, o.getString("name"), o.getInt("versionCode"),
                    o.getString("versionName"), o.getString("publicKey"),
                    o.getString("repositoryUrl"), fileName, o.getString("author", ""),
                    o.getString("sha256"), o.getString("signature"), o.getString("host", "pipepipe")
                )
            }.also { installedStateError = null }
        }.getOrElse {
            Log.e(TAG, "Cannot read plugin installation state", it)
            installedStateError = it.message ?: "Cannot read plugin installation state"
            emptyList()
        }
    }

    fun getStateError(): String? = installedStateError

    private fun checkedInstalled(context: Context): List<InstalledPlugin> = getInstalled(context).also {
        installedStateError?.let { error -> throw PluginException(error) }
    }

    private fun trustedPublishers(context: Context): JsonObject {
        val json = state(context).getString(KEY_PUBLISHERS, "{}")
        return JsonParser.`object`().from(json)
    }

    fun trustedPublisher(context: Context, pluginId: String): String? = try {
        trustedPublishers(context).getString(pluginId, null)
    } catch (e: Exception) {
        // An unreadable pin must never be treated as a new, untrusted first installation.
        Log.e(TAG, "Cannot read trusted plugin publishers", e)
        "invalid-publisher-state"
    }

    private fun saveInstalled(
        context: Context,
        plugins: List<InstalledPlugin>,
        pin: Pair<String, String>? = null,
        updateSource: PluginUpdateSource? = null,
        revokedUpdatePlugin: String? = null
    ) {
        checkedInstalled(context)
        val array = JsonArray()
        plugins.forEach { plugin ->
            array.add(
                JsonObject().apply {
                    put("pluginId", plugin.pluginId)
                    put("name", plugin.name)
                    put("versionCode", plugin.versionCode)
                    put("versionName", plugin.versionName)
                    put("publicKey", plugin.publicKey)
                    put("repositoryUrl", plugin.repositoryUrl)
                    put("fileName", plugin.fileName)
                    put("author", plugin.author)
                    put("sha256", plugin.sha256)
                    put("signature", plugin.signature)
                    put("host", plugin.host)
                }
            )
        }
        val preferences = state(context)
        val editor = preferences.edit().putString(KEY_INSTALLED, JsonWriter.string(array))
        if (pin != null) {
            val publishers = trustedPublishers(context).apply { put(pin.first, pin.second) }
            editor.putString(KEY_PUBLISHERS, JsonWriter.string(publishers))
        }
        if (updateSource != null) {
            val publisher = requireNotNull(pin)
            PluginUpdateSources.approve(preferences, editor, publisher.first, publisher.second, updateSource)
        }
        revokedUpdatePlugin?.let { PluginUpdateSources.revoke(preferences, editor, it) }
        if (!editor.commit()) throw IOException("Cannot save plugin installation state")
    }

    /** Configured remote catalogs and explicitly approved direct sources, never receipt URLs. */
    fun getApprovedUpdateSources(context: Context, installed: InstalledPlugin): List<ApprovedPluginUpdateSource> = synchronized(mutationLock) {
        if (!isEnabled(context) || !canManage(context) || !matchesInstalled(context, installed)) return@synchronized emptyList()
        val preferences = state(context)
        val revision = PluginUpdateSources.revision(preferences)
        val configured = getRepositories(context).filterNot(::isLocalRepository).map { catalog ->
            ApprovedPluginUpdateSource(
                installed.pluginId,
                installed.publicKey,
                PluginUpdateSource(PluginUpdateSources.normalizeCatalog(catalog)),
                revision,
                false
            )
        }
        val direct = PluginUpdateSources.read(preferences).filter {
            it.pluginId == installed.pluginId && it.publicKey == installed.publicKey
        }.map { ApprovedPluginUpdateSource(it.pluginId, it.publicKey, it.source, revision, true) }
        (configured + direct).distinct()
    }

    fun getDirectUpdateSources(context: Context): List<ApprovedPluginUpdateSource> = synchronized(mutationLock) {
        if (!canManage(context)) return@synchronized emptyList()
        val installed = checkedInstalled(context).associateBy { it.pluginId }
        val preferences = state(context)
        val revision = PluginUpdateSources.revision(preferences)
        PluginUpdateSources.read(preferences).filter { installed[it.pluginId]?.publicKey == it.publicKey }
            .map { ApprovedPluginUpdateSource(it.pluginId, it.publicKey, it.source, revision, true) }
    }

    fun approveUpdateSource(context: Context, installed: InstalledPlugin, source: PluginUpdateSource) = synchronized(mutationLock) {
        requireManagementAccess(context)
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        if (!matchesInstalled(context, installed)) throw PluginException("The installed plugin changed; check for updates again")
        val preferences = state(context)
        val editor = preferences.edit()
        PluginUpdateSources.approve(preferences, editor, installed.pluginId, installed.publicKey, source)
        if (!editor.commit()) throw IOException("Cannot save the plugin update source")
    }

    fun revokeUpdateSource(context: Context, pluginId: String) = synchronized(mutationLock) {
        requireManagementAccess(context)
        val preferences = state(context)
        val editor = preferences.edit()
        PluginUpdateSources.revoke(preferences, editor, pluginId)
        if (!editor.commit()) throw IOException("Cannot remove the plugin update source")
    }

    fun isUpdateSourceApproved(context: Context, installed: InstalledPlugin, snapshot: ApprovedPluginUpdateSource): Boolean = synchronized(mutationLock) {
        snapshot in getApprovedUpdateSources(context, installed)
    }

    fun resolveUpdateSource(context: Context, snapshot: ApprovedPluginUpdateSource): List<PluginRepository> = resolveUpdateSource(context, snapshot, ::fetchSourceText)

    internal fun resolveUpdateSource(
        context: Context,
        snapshot: ApprovedPluginUpdateSource,
        fetchText: (String) -> String
    ): List<PluginRepository> {
        requireCurrentUpdateSource(context, snapshot)
        return PluginSourceResolver.resolveUpdateSource(snapshot.source) { url ->
            // A source removed during discovery must not start more network requests.
            if (!isCurrentUpdateSource(context, snapshot)) throw CancellationException("The plugin update source is no longer approved")
            fetchText(url)
        }.also { requireCurrentUpdateSource(context, snapshot) }
    }

    private fun matchesInstalled(context: Context, baseline: InstalledPlugin): Boolean = checkedInstalled(context).any {
        it.pluginId == baseline.pluginId && it.publicKey == baseline.publicKey &&
            it.versionCode == baseline.versionCode && it.sha256.equals(baseline.sha256, ignoreCase = true)
    }

    private fun isCurrentUpdateSource(context: Context, snapshot: ApprovedPluginUpdateSource): Boolean = synchronized(mutationLock) {
        val installed = checkedInstalled(context).firstOrNull { it.pluginId == snapshot.pluginId } ?: return@synchronized false
        isUpdateSourceApproved(context, installed, snapshot)
    }

    private fun requireCurrentUpdateSource(context: Context, snapshot: ApprovedPluginUpdateSource) {
        if (!isCurrentUpdateSource(context, snapshot)) throw PluginException("The plugin update source is no longer approved")
    }

    @JvmStatic
    fun getRepositories(context: Context): List<String> = (listOf(BUILTIN_REPOSITORY) + userRepositories(context)).distinct()

    private fun userRepositories(context: Context): List<String> = runCatching {
        val array = JsonParser.array().from(state(context).getString(KEY_REPOSITORIES, "[]"))
        (0 until array.size).map { PluginLocalSources.requireSource(array.getString(it)) }
    }.getOrDefault(emptyList())

    @JvmStatic
    fun addRepository(context: Context, url: String) = synchronized(mutationLock) {
        requireManagementAccess(context)
        val canonical = PluginLocalSources.requireRemoteUrl(url.trim())
        val updated = (userRepositories(context) + canonical).distinct().filter { it != BUILTIN_REPOSITORY }
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        val preferences = state(context)
        val editor = preferences.edit().putString(KEY_REPOSITORIES, JsonWriter.string(JsonArray(updated)))
        PluginUpdateSources.invalidate(preferences, editor)
        check(editor.commit())
    }

    @JvmStatic
    fun removeRepository(context: Context, url: String) = synchronized(mutationLock) {
        requireManagementAccess(context)
        val source = PluginLocalSources.requireSource(url)
        val updated = userRepositories(context).filter {
            if (isLocalRepository(it) || isLocalRepository(source)) {
                it != source
            } else {
                PluginUpdateSources.normalizeCatalog(it) != PluginUpdateSources.normalizeCatalog(source)
            }
        }
        val preferences = state(context)
        val editor = preferences.edit().putString(KEY_REPOSITORIES, JsonWriter.string(JsonArray(updated)))
        PluginUpdateSources.removeRepository(preferences, editor, source)
        check(editor.commit())
        if (isLocalRepository(url) && !PluginLocalSources.deleteCatalog(context, url)) {
            Log.w(TAG, "Could not remove an unused local repository snapshot")
        }
    }

    fun isLocalRepository(source: String): Boolean = PluginLocalSources.isLocal(source)

    fun requiresLocalPackage(entry: PluginRepository.Entry): Boolean = PluginLocalSources.isLocalPackage(entry.packageUrl)

    fun requiresLocalPackage(source: String, entry: PluginRepository.Entry): Boolean = isLocalRepository(source) || requiresLocalPackage(entry)

    /** The caller owns the stream; no repository is saved until addLocalRepository is called. */
    fun prepareLocalCatalog(input: InputStream, displayName: String = "Local repository"): PreparedLocalPluginCatalog = PluginLocalSources.prepareCatalog(input, displayName)

    fun addLocalRepository(context: Context, catalog: PreparedLocalPluginCatalog): String = synchronized(mutationLock) {
        requireManagementAccess(context)
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        val created = PluginLocalSources.saveCatalog(context, catalog)
        try {
            val updated = (userRepositories(context) + catalog.source).distinct()
            requireManagementAccess(context)
            if (!isEnabled(context)) throw PluginException("Plugins are disabled")
            val preferences = state(context)
            val editor = preferences.edit().putString(KEY_REPOSITORIES, JsonWriter.string(JsonArray(updated)))
            PluginUpdateSources.invalidate(preferences, editor)
            check(editor.commit())
            catalog.source
        } catch (error: Exception) {
            if (created) PluginLocalSources.deleteCatalog(context, catalog.source)
            throw error
        }
    }

    /** Call after NewPipe.init and before any services or saved extractor objects are used. */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun loadInstalledPlugins(context: Context, safeMode: Boolean = false) {
        if (startupAttempted) return
        startupAttempted = true
        if (!isEnabled(context)) return
        if (safeMode) {
            getInstalled(context).forEach {
                loadErrors[it.pluginId] = PluginLoadDiagnostics.Failure(context.getString(R.string.plugins_safe_mode))
            }
            return
        }
        loadedProfileId = ProfileManager.getActiveProfileId(context)
        val installed = getInstalled(context)
        if (installedStateError != null) return
        for (plugin in installed) {
            var requestedApi: String? = null
            try {
                load(context, plugin) { requestedApi = it.apiVersion }
            } catch (e: Throwable) {
                // An external LinkageError must not prevent built-in services from starting.
                val failure = PluginLoadDiagnostics.describe(
                    plugin,
                    requestedApi,
                    e,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE,
                    Build.VERSION.SDK_INT
                )
                Log.e(TAG, failure.report ?: failure.summary)
                loadErrors[plugin.pluginId] = failure
            }
        }
        cleanupUnusedPackages(context)
    }

    private fun load(context: Context, plugin: InstalledPlugin, onManifest: (PluginManifest) -> Unit) {
        val file = File(pluginDir(context), plugin.fileName)
        if (!file.isFile) throw PluginException("Package file missing")
        PluginInstallPolicy.checkPublisher(trustedPublisher(context, plugin.pluginId), plugin.publicKey)
        PluginPackage.verify(file, plugin.sha256, plugin.signature, plugin.publicKey)
        val manifest = PluginPackage.readManifest(file)
        onManifest(manifest)
        PluginInstallPolicy.requireCompatible(manifest, plugin.sha256, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
        if (manifest.pluginId != plugin.pluginId || manifest.name != plugin.name ||
            manifest.versionCode != plugin.versionCode || manifest.host != plugin.host
        ) {
            throw PluginException("Package does not match installed plugin")
        }
        builtInServiceName(manifest.pluginId, manifest.name)?.let {
            throw PluginException("$it is already built into WizeStream")
        }
        if (!PluginPackage.hasDex(file)) throw PluginException("Package has no Android code")
        if (!file.setReadOnly()) throw IOException("Cannot protect plugin package")
        val id = serviceIdFor(manifest)
        if (ServiceList.getById(id) != null || isolated.containsKey(id)) throw PluginException("Service id is already registered")
        if (wantsIsolation(context, plugin.pluginId)) {
            // Preserve isolation across upgrades and revoked grants. Only the broker may
            // execute this package, and only after checking the active profile's authorization.
            isolated[id] = manifest
            loadedPackageHashes[plugin.pluginId] = plugin.sha256
            loadedFiles.add(plugin.fileName)
            return
        }
        val optimized = codeCacheDir(context, plugin.pluginId).apply { mkdirs() }
        val parent = if (manifest.host == WizeStreamPluginApi.HOST) {
            javaClass.classLoader
        } else {
            PluginRuntimeLoader.parentForPlugins(context)
        }
        val loader = DexClassLoader(file.absolutePath, optimized.absolutePath, null, parent)
        val prefs = AndroidPluginPreferences(context, manifest.pluginId, manifest.settings, loadedProfileId!!)
        val service = PluginLoader.createService(
            loader,
            manifest,
            id,
            object : WizeStreamPluginContext {
                override fun getPluginId(): String = manifest.pluginId
                override fun getPreferences(): PluginPreferences = prefs
                override fun getHostVersionCode(): Int = BuildConfig.VERSION_CODE
                override fun getHostVersionName(): String = BuildConfig.VERSION_NAME
                override fun getProfileId(): String = prefs.profileId
            }
        )
        if (manifest.host != WizeStreamPluginApi.HOST) {
            service.tokens = LegacyPluginCredentials.resolveToken(manifest.settings, prefs)
        }
        ServiceList.register(service)
        loaded[id] = manifest
        loadedPackageHashes[plugin.pluginId] = plugin.sha256
        classLoaders.add(manifest to loader)
        loadedFiles.add(plugin.fileName)
        loadIcon(file, manifest, id)
    }

    private fun loadIcon(file: File, manifest: PluginManifest, id: Int) {
        runCatching {
            val bytes = PluginPackage.readIcon(file, manifest) ?: return
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..PluginManifest.ICON_MAX_DIMENSION ||
                bounds.outHeight !in 1..PluginManifest.ICON_MAX_DIMENSION
            ) {
                return
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { icons[id] = it }
        }.onFailure { Log.w(TAG, "Ignoring invalid plugin icon", it) }
    }

    @JvmStatic
    fun getIcon(context: Context, serviceId: Int): Drawable? = icons[serviceId]?.let {
        BitmapDrawable(context.resources, it)
    }

    @JvmStatic fun getLoadedManifest(serviceId: Int): PluginManifest? = loaded[serviceId]

    internal fun settingsManifest(serviceId: Int): PluginManifest? = loaded[serviceId] ?: isolated[serviceId]

    internal fun isolatedServiceId(pluginId: String): Int? = isolated.entries.firstOrNull { it.value.pluginId == pluginId }?.key

    internal fun wantsIsolation(context: Context, pluginId: String): Boolean = state(context).getBoolean("isolated.$pluginId", false)

    internal fun setIsolation(context: Context, pluginId: String, enabled: Boolean) = synchronized(mutationLock) {
        requireManagementAccess(context)
        require(!KidsMode.isEnabled(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val plugin = getInstalled(context).single { it.pluginId == pluginId }
        check(loadedPackageHashes[pluginId] == plugin.sha256)
        check(state(context).edit().putBoolean("isolated.$pluginId", enabled).commit())
    }

    @JvmStatic fun isPluginService(service: StreamingService): Boolean = loaded.containsKey(service.serviceId)
    fun getLoadedManifests(): List<PluginManifest> = loaded.values.toList()
    fun getLoadError(pluginId: String): String? = loadErrors[pluginId]?.summary
    fun getLoadDiagnostics(pluginId: String): String? = loadErrors[pluginId]?.report
    fun isLoaded(pluginId: String): Boolean = loaded.values.any { it.pluginId == pluginId }
    fun getServiceIdByPluginId(pluginId: String): Int? = loaded.entries.firstOrNull { it.value.pluginId == pluginId }?.key

    @JvmStatic
    fun findPluginClass(name: String): Class<*>? {
        for ((_, loader) in classLoaders) {
            try {
                return Class.forName(name, false, loader)
            } catch (_: ClassNotFoundException) { }
        }
        return null
    }

    @get:JvmStatic
    val hostAndPluginsClassLoader: ClassLoader = object : ClassLoader(PluginManager::class.java.classLoader) {
        override fun findClass(name: String): Class<*> = PluginRuntimeLoader.findRuntimeClass(name) ?: findPluginClass(name) ?: throw ClassNotFoundException(name)
    }

    internal fun fetchSourceText(url: String): String = download(url, PluginLocalSources.MAX_CATALOG_BYTES, "application/json").toString(Charsets.UTF_8)

    fun fetchRepository(url: String): PluginRepository = PluginRepository.parse(PluginLocalSources.requireRemoteUrl(url), fetchSourceText(url))

    /** Keep source as the identity: a local repository's SDK URL is an internal resolution base. */
    fun fetchRepository(context: Context, source: String): PluginRepository = if (isLocalRepository(source)) {
        PluginLocalSources.readCatalog(context, source)
    } else {
        fetchRepository(source)
    }

    /** The caller owns the stream and must close the prepared package after use or cancellation. */
    fun prepareLocalPackage(context: Context, input: InputStream): PreparedPluginPackage {
        requireManagementAccess(context)
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        return PluginLocalSources.preparePackage(context, input)
    }

    fun installLocalPackage(context: Context, source: String, entry: PluginRepository.Entry, prepared: PreparedPluginPackage) {
        PluginLocalSources.requireSource(source)
        if (requiresLocalPackage(entry) && !isLocalRepository(source)) throw PluginException("Local package metadata requires a local repository identity")
        installVerified(context, source, entry, openInput = prepared::openStream)
    }

    fun installLocalPackage(context: Context, source: String, entry: PluginRepository.Entry, input: InputStream) {
        prepareLocalPackage(context, input).use { installLocalPackage(context, source, entry, it) }
    }

    @Throws(IOException::class, PluginException::class)
    fun install(context: Context, repositoryUrl: String, entry: PluginRepository.Entry) = install(context, repositoryUrl, entry, null)

    /** Optional source consent is saved in the same transaction as the verified installation. */
    @Throws(IOException::class, PluginException::class)
    fun install(context: Context, repositoryUrl: String, entry: PluginRepository.Entry, updateSource: PluginUpdateSource?) {
        requireManagementAccess(context)
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        val approvedSource = updateSource?.let(PluginUpdateSources::normalize)
        val sourceRevision = approvedSource?.let { synchronized(mutationLock) { PluginUpdateSources.revision(state(context)) } }
        val source = PluginLocalSources.requireSource(repositoryUrl)
        if (requiresLocalPackage(source, entry)) throw PluginException("Select the local plugin package for this catalog entry")
        builtInServiceName(entry.pluginId, entry.name)?.let {
            throw PluginException(context.getString(R.string.plugin_already_builtin, it))
        }
        PluginInstallPolicy.requireCompatible(entry, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
        PluginInstallPolicy.checkPublisher(trustedPublisher(context, entry.pluginId), entry.publicKey)
        val bytes = download(entry.packageUrl, MAX_PACKAGE_SIZE)
        val consentGuard: (() -> Unit)? = sourceRevision?.let { expected ->
            {
                if (PluginUpdateSources.revision(state(context)) != expected) {
                    throw PluginException("Plugin update sources changed; confirm the installation again")
                }
            }
        }
        installVerified(context, source, entry, updateSource = approvedSource, updateGuard = consentGuard) { bytes.inputStream() }
    }

    /**
     * Install only the reviewed update to an unchanged existing package. The candidate must come
     * from [resolveUpdateSource]; a project may explicitly link a catalog on another HTTPS host.
     */
    fun installUpdate(
        context: Context,
        installedBaseline: InstalledPlugin,
        sourceSnapshot: ApprovedPluginUpdateSource,
        repositoryUrl: String,
        entry: PluginRepository.Entry
    ) = installUpdate(context, installedBaseline, sourceSnapshot, repositoryUrl, entry) {
        download(entry.packageUrl, MAX_PACKAGE_SIZE)
    }

    /** Injectable transport exercises the same pre-download and final transaction guards. */
    internal fun installUpdate(
        context: Context,
        installedBaseline: InstalledPlugin,
        sourceSnapshot: ApprovedPluginUpdateSource,
        repositoryUrl: String,
        entry: PluginRepository.Entry,
        downloadPackage: () -> ByteArray
    ) {
        val guard = { requireReviewedUpdate(context, installedBaseline, sourceSnapshot, repositoryUrl, entry) }
        synchronized(mutationLock) { guard() }
        val bytes = downloadPackage()
        if (bytes.size > MAX_PACKAGE_SIZE) throw PluginException("Package is too large")
        installVerified(context, repositoryUrl, entry, updateGuard = guard) { bytes.inputStream() }
    }

    private fun requireReviewedUpdate(
        context: Context,
        baseline: InstalledPlugin,
        snapshot: ApprovedPluginUpdateSource,
        repositoryUrl: String,
        entry: PluginRepository.Entry
    ) {
        requireManagementAccess(context)
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        if (!matchesInstalled(context, baseline)) throw PluginException("The installed plugin changed; check for updates again")
        if (!isUpdateSourceApproved(context, baseline, snapshot)) throw PluginException("The plugin update source is no longer approved")
        val catalog = PluginUpdateSources.normalizeCatalog(repositoryUrl)
        if (snapshot.source.projectUrl == null && catalog != snapshot.source.catalogUrl) {
            throw PluginException("The update catalog is not the approved source")
        }
        PluginLocalSources.requireRemoteUrl(entry.packageUrl)
        if (entry.pluginId != baseline.pluginId || entry.publicKey != baseline.publicKey || entry.versionCode <= baseline.versionCode) {
            throw PluginException("The update does not match the installed plugin and publisher")
        }
        PluginInstallPolicy.checkPublisher(trustedPublisher(context, baseline.pluginId), entry.publicKey)
        PluginInstallPolicy.requireCompatible(entry, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
    }

    /** Also used by instrumentation tests with signed fixture bytes; never executes a package. */
    internal fun installDownloaded(
        context: Context,
        repositoryUrl: String,
        entry: PluginRepository.Entry,
        bytes: ByteArray
    ) = installDownloaded(context, repositoryUrl, entry, bytes, null)

    internal fun installDownloaded(
        context: Context,
        repositoryUrl: String,
        entry: PluginRepository.Entry,
        bytes: ByteArray,
        updateSource: PluginUpdateSource?
    ) {
        PluginLocalSources.requireRemoteUrl(repositoryUrl)
        PluginLocalSources.requireRemoteUrl(entry.packageUrl)
        if (bytes.size > MAX_PACKAGE_SIZE) throw PluginException("Package is too large")
        installVerified(context, repositoryUrl, entry, updateSource = updateSource) { bytes.inputStream() }
    }

    private fun installVerified(
        context: Context,
        source: String,
        entry: PluginRepository.Entry,
        updateSource: PluginUpdateSource? = null,
        updateGuard: (() -> Unit)? = null,
        openInput: () -> InputStream
    ) = synchronized(mutationLock) {
        requireManagementAccess(context)
        if (!isEnabled(context)) throw PluginException("Plugins are disabled")
        updateGuard?.invoke()
        PluginInstallPolicy.requireHttps(entry.packageUrl)
        PluginInstallPolicy.requireCompatible(entry, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
        val existing = checkedInstalled(context).firstOrNull { it.pluginId == entry.pluginId }
        PluginInstallPolicy.checkPublisher(trustedPublisher(context, entry.pluginId) ?: existing?.publicKey, entry.publicKey)
        if (existing != null && entry.versionCode <= existing.versionCode) {
            throw PluginException("Only a newer plugin version can replace the installed version")
        }
        val dir = pluginDir(context).apply { if (!isDirectory && !mkdirs()) throw IOException("Cannot create plugin directory") }
        val temporary = File.createTempFile("install-", ".tmp", dir)
        try {
            FileOutputStream(temporary).use { output ->
                if (!temporary.setReadOnly()) throw IOException("Cannot protect plugin package")
                openInput().use { PluginLocalSources.copyLimited(it, output, MAX_PACKAGE_SIZE, "Plugin package") }
                output.fd.sync()
            }
            PluginPackage.verify(temporary, entry.sha256, entry.signature, entry.publicKey)
            val manifest = PluginPackage.readManifest(temporary)
            PluginInstallPolicy.checkManifest(entry, manifest, builtIns())
            PluginInstallPolicy.requireCompatible(manifest, entry.sha256, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
            if (!PluginPackage.hasDex(temporary)) throw PluginException("Package has no Android code")
            val id = serviceIdFor(manifest)
            val conflict = getInstalled(context).firstOrNull {
                it.pluginId != manifest.pluginId && (
                    PluginInstallPolicy.serviceId(it.pluginId) == id ||
                        it.name.trim().equals(manifest.name.trim(), ignoreCase = true)
                    )
            }
            if (conflict != null) throw PluginException("Service is already supplied by ${conflict.name}")
            updateGuard?.invoke()
            val fileName = "${manifest.pluginId}-${manifest.versionCode}-${entry.sha256.take(16)}.ppp"
            val target = File(dir, fileName)
            if (target.exists()) {
                PluginPackage.verify(target, entry.sha256, entry.signature, entry.publicKey)
            } else if (!temporary.renameTo(target)) {
                throw IOException("Cannot save plugin package")
            }
            // Old loaded files stay until process restart, including lazily resolved classes.
            val updated = getInstalled(context).filter { it.pluginId != entry.pluginId } + InstalledPlugin(
                manifest.pluginId, manifest.name, manifest.versionCode, manifest.versionName,
                entry.publicKey, source, fileName, manifest.author, entry.sha256, entry.signature,
                manifest.host
            )
            requireManagementAccess(context)
            if (!isEnabled(context)) throw PluginException("Plugins are disabled")
            updateGuard?.invoke()
            saveInstalled(context, updated, entry.pluginId to entry.publicKey, updateSource)
        } finally {
            temporary.delete()
        }
    }

    fun uninstall(context: Context, pluginId: String) = synchronized(mutationLock) {
        requireManagementAccess(context)
        saveInstalled(context, checkedInstalled(context).filter { it.pluginId != pluginId }, revokedUpdatePlugin = pluginId)
        // Deliberately keep publisher pins, profile preferences and all saved service data.
        cleanupUnusedPackages(context)
    }

    private fun cleanupUnusedPackages(context: Context) {
        val keep = getInstalled(context).map { it.fileName }.toSet() + loadedFiles
        if (installedStateError != null) return
        pluginDir(context).listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
    }

    private fun download(url: String, maxBytes: Long, accept: String? = null): ByteArray {
        var current = PluginLocalSources.requireRemoteUrl(url)
        val client = downloadClient()
        repeat(6) {
            val request = Request.Builder().url(current).header("User-Agent", DownloaderImpl.USER_AGENT).apply {
                if (accept != null) {
                    header("Accept", accept)
                    // Revalidate mutable indexes even when the host's shared client has a cache.
                    header("Cache-Control", "no-cache")
                }
            }.build()
            client.newCall(request).execute().use { response ->
                if (response.code in 300..399) {
                    val location = response.header("Location") ?: throw IOException("Redirect has no destination")
                    val target = response.request.url.resolve(location) ?: throw IOException("Invalid redirect")
                    current = PluginLocalSources.requireRemoteUrl(target.toString())
                } else {
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $current")
                    val body = response.body ?: throw IOException("Empty response")
                    if (body.contentLength() > maxBytes) throw IOException("Response is too large")
                    val source = body.source()
                    if (source.request(maxBytes + 1)) throw IOException("Response is too large")
                    return source.readByteArray()
                }
            }
        }
        throw IOException("Too many redirects")
    }

    internal fun downloadClient() = DownloaderImpl.getInstance().client.newBuilder().apply {
        // Catalog/package requests never receive a logged-in service's cookies or interceptors.
        // Retain the host's connection guard so later redirects cannot reuse a retired pool.
        interceptors().removeAll {
            it !is org.schabi.newpipe.network.ProxyConnectionGeneration && it !is org.schabi.newpipe.network.VpnRequestInterceptor
        }
        networkInterceptors().removeAll { it !is org.schabi.newpipe.network.VpnRequestInterceptor }
        cookieJar(CookieJar.NO_COOKIES)
        followRedirects(false)
        followSslRedirects(false)
    }.build()
}
