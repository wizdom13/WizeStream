/* SPDX-License-Identifier: GPL-3.0-or-later
 * Adapted from PipePipeClient 43ef494c1a1792a774c223e1982ff1e794c49017.
 */
package org.schabi.newpipe.settings

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.plugin.PluginUpdateCoordinator
import org.schabi.newpipe.plugin.PluginUpdateDialogFragment
import org.schabi.newpipe.plugin.PluginUpdateNotifications
import org.schabi.newpipe.plugin.PluginUpdateSource
import org.schabi.newpipe.plugin.PluginUpdateState
import org.schabi.newpipe.profiles.KidsMode
import org.schabi.newpipe.util.NavigationHelper

/**
 * Opt-in switch, repositories, installed and available plugins.
 *
 * Plugins are off by default and enabling them requires confirming a warning that states
 * they bypass store review (F-Droid inclusion policy, "explicit user consent").
 */
class PluginSettingsFragment : BasePreferenceFragment() {

    private val disposables = CompositeDisposable()
    private var repositories: Map<String, Result<PluginRepository>> = emptyMap()
    private var restartSnackbar: Snackbar? = null
    private var repositoryFetch: Disposable? = null
    private var refreshing = false
    private var installing = false
    private var updates = PluginUpdateState()
    private val sourceActions = PluginSourceActions(
        fragment = this,
        knownRepositories = { repositories },
        onChanged = {
            rebuild()
            refreshRepositories()
        },
        onBusyChanged = { rebuild() },
        installRemote = ::install,
        installLocal = ::installLocal,
        installRemoteWithUpdates = ::installWithUpdateSource
    )
    private val busy: Boolean get() = installing || sourceActions.isBusy

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        sourceActions.restoreState(savedInstanceState)
        setPreferencesFromResource(R.xml.plugin_settings, rootKey)

        val enabledSwitch = requirePreference<SwitchPreferenceCompat>(R.string.plugins_enabled_key)
        enabledSwitch.isPersistent = false
        enabledSwitch.isChecked = PluginManager.isEnabled(requireContext())
        enabledSwitch.isEnabled = PluginManager.isPlatformSupported() && PluginManager.canManage(requireContext())
        if (!PluginManager.isPlatformSupported()) enabledSwitch.summary = getString(R.string.plugins_android_version)
        enabledSwitch.setOnPreferenceChangeListener { _, newValue ->
            if (newValue == true) {
                confirmEnable(enabledSwitch)
            } else {
                PluginManager.setEnabled(requireContext(), false)
                PluginUpdateCoordinator.initialize(requireContext())
                enabledSwitch.isChecked = false
                rebuild()
                showRestartHint()
            }
            false
        }
        requirePreference<SwitchPreferenceCompat>(R.string.plugins_show_nsfw_key).apply {
            isPersistent = false
            setOnPreferenceChangeListener { _, value ->
                if (value == true) {
                    PluginNsfwConsentDialog.show(this@PluginSettingsFragment)
                } else if (PluginNsfwPreferences.canEnable(requireContext())) {
                    PluginNsfwPreferences.hide(requireContext())
                    rebuild()
                }
                false
            }
        }
        childFragmentManager.setFragmentResultListener(PluginNsfwConsentDialog.TAG, this) { _, _ -> rebuild() }
        rebuild()
        refreshRepositories(localOnly = true)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        PluginUpdateCoordinator.observe(requireContext()).observe(viewLifecycleOwner) {
            updates = it
            rebuild()
        }
    }

    override fun onDestroyView() {
        sourceActions.onDestroyView()
        repositoryFetch?.dispose()
        refreshing = false
        disposables.clear()
        installing = false
        restartSnackbar?.dismiss()
        restartSnackbar = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        sourceActions.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        updates = PluginUpdateCoordinator.state(requireContext())
        rebuild()
        if (PluginManager.isRestartRequired(requireContext())) showRestartHint()
        val intent = requireActivity().intent
        if (intent.getBooleanExtra(PluginUpdateNotifications.EXTRA_REVIEW, false) &&
            PluginManager.isEnabled(requireContext()) && PluginManager.canManage(requireContext())
        ) {
            intent.removeExtra(PluginUpdateNotifications.EXTRA_REVIEW)
            view?.post { if (isAdded) PluginUpdateDialogFragment.show(parentFragmentManager) }
        }
    }

    override fun onDestroy() {
        disposables.clear()
        super.onDestroy()
    }

    private fun confirmEnable(enabledSwitch: SwitchPreferenceCompat) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.plugins_warning_title)
            .setMessage(R.string.plugins_warning_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.plugins_warning_accept) { _, _ ->
                PluginManager.setEnabled(requireContext(), true)
                PluginUpdateCoordinator.initialize(requireContext())
                enabledSwitch.isChecked = true
                rebuild()
                refreshRepositories()
                if (PluginManager.getInstalled(requireContext()).isNotEmpty()) {
                    showRestartHint()
                }
            }
            .show()
    }

    /** Recreate everything below the switch from the current state. */
    private fun rebuild() {
        val screen = preferenceScreen
        for (i in screen.preferenceCount - 1 downTo 0) {
            val pref = screen.getPreference(i)
            if (pref.key != getString(R.string.plugins_enabled_key) &&
                pref.key != getString(R.string.plugins_show_nsfw_key)
            ) {
                screen.removePreference(pref)
            }
        }
        val context = requireContext()
        val enabled = PluginManager.isEnabled(context)
        val canManage = PluginManager.canManage(context)
        requirePreference<SwitchPreferenceCompat>(R.string.plugins_enabled_key).apply {
            isChecked = enabled
            isEnabled = PluginManager.isPlatformSupported() && canManage
        }
        requirePreference<SwitchPreferenceCompat>(R.string.plugins_show_nsfw_key).apply {
            isVisible = enabled
            isChecked = PluginNsfwPreferences.isVisible(context)
            isEnabled = PluginNsfwPreferences.canEnable(context)
            setSummary(if (KidsMode.isEnabled(context)) R.string.plugins_nsfw_kids_mode_summary else R.string.plugins_show_nsfw_summary)
        }
        if (!PluginManager.isEnabled(context)) {
            return
        }

        if (!PluginManager.canManage(context)) {
            screen.addPreference(info(getString(R.string.plugins_parent_access)))
            return
        }
        populatePluginPreferences(screen, context)
    }

    private fun populatePluginPreferences(screen: PreferenceScreen, context: Context) {
        val installed = PluginManager.getInstalled(context)
        PluginManager.getStateError()?.let { error ->
            screen.addPreference(info(getString(R.string.plugin_state_failed, error)))
            return
        }
        val sources = category(R.string.plugins_add_sources)
        sources.addPreference(
            sourceAction("plugins_add_repository", R.string.plugins_add_repository, R.string.plugins_add_repository_summary) {
                sourceActions.showAddRepository()
            }
        )
        sources.addPreference(
            sourceAction("plugins_install_project", R.string.plugins_install_project, R.string.plugins_install_project_summary) {
                sourceActions.showInstallFromProject()
            }
        )
        sources.addPreference(
            sourceAction("plugins_install_file", R.string.plugins_install_file, R.string.plugins_install_file_summary) {
                sourceActions.chooseLocalPackage()
            }
        )
        if (sourceActions.isBusy) sources.addPreference(info(getString(R.string.plugins_source_loading)))
        addUpdatePreferences()
        val installedCategory = category(R.string.plugins_installed)
        if (installed.isNotEmpty()) {
            installedCategory.addPreference(manualUpdatePreference("plugins_check_installed_updates"))
        }
        if (installed.isEmpty()) {
            installedCategory.addPreference(info(getString(R.string.plugins_none_installed)))
        }
        for (plugin in installed) {
            val error = PluginManager.getLoadError(plugin.pluginId)
            val available = availableEntries().firstOrNull {
                it.second.pluginId == plugin.pluginId && it.second.publicKey == plugin.publicKey
            }
            val availableUpdate = updates.offers.firstOrNull { it.installed.pluginId == plugin.pluginId }
            val localUpdate = available?.takeIf { (source, entry) ->
                PluginManager.requiresLocalPackage(source, entry) && entry.versionCode > plugin.versionCode &&
                    PluginManager.compatibilityError(entry) == null &&
                    (availableUpdate == null || entry.versionCode >= availableUpdate.entry.versionCode)
            }
            // Remote upgrades require a current offer from an approved update source.
            val updatable = availableUpdate != null || localUpdate != null
            installedCategory.addPreference(
                Preference(context).apply {
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    title = plugin.name
                    summary = hostLine(plugin.host) + authorLine(plugin.author.ifEmpty { loadedAuthor(plugin.pluginId) }) + when {
                        error != null -> getString(R.string.plugin_status_error, plugin.versionName, error)

                        PluginManager.getServiceIdByPluginId(plugin.pluginId)?.let {
                            PluginManager.getLoadedManifest(it)?.versionCode
                        } == plugin.versionCode -> getString(R.string.plugin_status_loaded, plugin.versionName)

                        else -> getString(R.string.plugin_status_pending, plugin.versionName)
                    } + if (updatable) {
                        " · " + getString(R.string.plugin_update) + " " +
                            (localUpdate?.second?.versionName ?: availableUpdate!!.entry.versionName)
                    } else {
                        ""
                    }
                    isEnabled = !busy
                    setOnPreferenceClickListener {
                        showInstalledActions(plugin, updatable, localUpdate)
                        true
                    }
                }
            )
        }

        val showNsfw = PluginNsfwPreferences.isVisible(context)
        val availableCategory = category(R.string.plugins_available)
        val notInstalled = availableEntries()
            .filter { (_, entry) ->
                installed.none { it.pluginId == entry.pluginId && it.publicKey == entry.publicKey }
            }
            .filter { (_, entry) -> !entry.isNsfw || showNsfw }
        for ((repoUrl, entry) in notInstalled) {
            availableCategory.addPreference(
                Preference(context).apply {
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    title = entry.name + " " + entry.versionName
                    // An installed identity cannot be claimed by a different publisher.
                    val otherAuthor = installed.firstOrNull { it.pluginId == entry.pluginId }
                    val builtIn = PluginManager.builtInServiceName(entry.pluginId, entry.name)
                    val trusted = PluginManager.trustedPublisher(context, entry.pluginId)
                    val differentPublisher = trusted != null && trusted != entry.publicKey
                    val compatibilityError = PluginManager.compatibilityError(entry)
                    summary = hostLine(entry.host) + authorLine(entry.author) + when {
                        builtIn != null -> getString(R.string.plugin_already_builtin, builtIn)
                        differentPublisher -> getString(R.string.plugin_key_changed)
                        otherAuthor != null -> getString(R.string.plugin_installed_other_publisher)
                        compatibilityError != null -> compatibilityError
                        else -> entry.description ?: entry.pluginId
                    }
                    isEnabled = compatibilityError == null && otherAuthor == null && builtIn == null &&
                        !differentPublisher && !busy
                    setOnPreferenceClickListener {
                        confirmInstall(repoUrl, entry)
                        true
                    }
                }
            )
        }

        if (notInstalled.isEmpty()) {
            availableCategory.addPreference(
                info(
                    getString(
                        when {
                            refreshing -> R.string.plugins_loading

                            PluginManager.getRepositories(context).any { it !in repositories } ->
                                R.string.plugins_catalog_refresh_required

                            else -> R.string.plugins_none_available
                        }
                    )
                )
            )
        }
        val repoCategory = category(R.string.plugins_repositories)
        repoCategory.addPreference(
            Preference(context).apply {
                title = getString(R.string.plugins_refresh)
                isIconSpaceReserved = false
                isEnabled = !refreshing && !busy
                setOnPreferenceClickListener {
                    refreshRepositories()
                    true
                }
            }
        )
        val repoUrls = PluginManager.getRepositories(context)
        if (repoUrls.isEmpty()) {
            repoCategory.addPreference(info(getString(R.string.plugins_no_repositories)))
        }
        for (url in repoUrls) {
            val result = repositories[url]
            val local = PluginManager.isLocalRepository(url)
            val label = if (local) result?.getOrNull()?.name ?: getString(R.string.plugins_local_repository) else url
            repoCategory.addPreference(
                Preference(context).apply {
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    title = result?.getOrNull()?.name ?: label
                    summary = result?.exceptionOrNull()?.let {
                        getString(R.string.plugin_repository_failed, label, it.message ?: it.javaClass.simpleName)
                    } ?: if (local) getString(R.string.plugins_local_repository_summary) else url
                    isEnabled = !busy
                    setOnPreferenceClickListener {
                        if (url == PluginManager.BUILTIN_REPOSITORY) {
                            return@setOnPreferenceClickListener true
                        }
                        MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.plugins_remove_repository)
                            .setMessage(label)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.delete) { _, _ ->
                                PluginManager.removeRepository(context, url)
                                repositories = repositories - url
                                rebuild()
                            }
                            .show()
                        true
                    }
                }
            )
        }
        if (PluginManager.AWESOME_REPOSITORY !in repoUrls) {
            repoCategory.addPreference(
                Preference(context).apply {
                    key = "plugins_add_awesome_repository"
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    title = getString(R.string.plugins_add_awesome_repository)
                    summary = getString(R.string.plugins_add_awesome_repository_summary)
                    isEnabled = !busy
                    setOnPreferenceClickListener {
                        sourceActions.addRepository(PluginManager.AWESOME_REPOSITORY)
                        true
                    }
                }
            )
        }
    }

    private fun addUpdatePreferences() {
        val context = requireContext()
        val category = category(R.string.plugin_updates_title)
        category.addPreference(
            SwitchPreferenceCompat(context).apply {
                key = "plugins_automatic_updates"
                isPersistent = false
                isIconSpaceReserved = false
                isSingleLineTitle = false
                setTitle(R.string.plugin_updates_automatic)
                setSummary(R.string.plugin_updates_automatic_summary)
                isChecked = PluginUpdateCoordinator.isAutomaticChecksEnabled(context)
                isEnabled = !busy
                setOnPreferenceChangeListener { _, value ->
                    if (value == true) {
                        MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.plugin_updates_automatic)
                            .setMessage(R.string.plugin_updates_automatic_consent)
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.plugins_warning_accept) { _, _ ->
                                if (PluginManager.isEnabled(context) && PluginManager.canManage(context)) {
                                    setAutomaticUpdateChecks(true)
                                }
                            }.show()
                    } else {
                        setAutomaticUpdateChecks(false)
                    }
                    false
                }
            }
        )
        category.addPreference(manualUpdatePreference("plugins_check_updates"))
        if (updates.offers.isNotEmpty() || updates.batch != null) {
            category.addPreference(
                Preference(context).apply {
                    key = "plugins_review_updates"
                    isIconSpaceReserved = false
                    isSingleLineTitle = false
                    title = when {
                        updates.batch?.finished == true -> getString(R.string.plugin_updates_finished)
                        updates.batch != null -> getString(R.string.plugin_updates_in_progress)
                        else -> resources.getQuantityString(R.plurals.plugin_updates_available_count, updates.offers.size, updates.offers.size)
                    }
                    setSummary(R.string.plugin_updates_review)
                    isEnabled = !busy
                    setOnPreferenceClickListener {
                        PluginUpdateDialogFragment.show(parentFragmentManager)
                        true
                    }
                }
            )
        }
    }

    private fun manualUpdatePreference(preferenceKey: String) = Preference(requireContext()).apply {
        key = preferenceKey
        isIconSpaceReserved = false
        isSingleLineTitle = false
        setTitle(if (updates.checking) R.string.plugin_updates_checking else R.string.plugin_updates_check_now)
        if (updates.lastCheckedAt > 0) {
            summary = getString(
                R.string.plugin_updates_last_check,
                DateUtils.getRelativeTimeSpanString(updates.lastCheckedAt)
            )
        }
        isEnabled = !busy && updates.batch?.finished != false
        setOnPreferenceClickListener {
            // A pending check is reviewable; a completed check is refreshed on demand.
            PluginUpdateDialogFragment.show(parentFragmentManager, checkNow = !updates.checking)
            refreshRepositories()
            true
        }
    }

    private fun setAutomaticUpdateChecks(enabled: Boolean) {
        runCatching {
            PluginUpdateCoordinator.setAutomaticChecksEnabled(requireContext(), enabled)
            if (enabled) PluginUpdateCoordinator.onAppLaunch(requireContext())
        }.onFailure { sourceActions.showError(it.message ?: it.javaClass.simpleName) }
        rebuild()
    }

    private fun sourceAction(key: String, title: Int, summary: Int, action: () -> Unit) = Preference(requireContext()).apply {
        this.key = key
        setTitle(title)
        setSummary(summary)
        isIconSpaceReserved = false
        isSingleLineTitle = false
        isEnabled = !busy
        setOnPreferenceClickListener {
            action()
            true
        }
    }

    /** "by xxx" followed by a line break, or nothing when the author is unknown. */
    private fun authorLine(author: String?): String = if (author.isNullOrBlank()) "" else getString(R.string.plugin_author, author) + "\n"

    private fun hostLine(host: String): String = when (host) {
        "wizestream" -> getString(R.string.plugin_host_wizestream)
        "pipepipe" -> getString(R.string.plugin_host_pipepipe)
        else -> getString(R.string.plugin_host_other, host)
    } + "\n"

    private fun loadedAuthor(pluginId: String): String? = installedPluginServiceId(pluginId)?.let { PluginManager.getLoadedManifest(it)?.author }

    private fun availableEntries(): List<Pair<String, PluginRepository.Entry>> = PluginInstallPolicy.preferredEntries(
        repositories.flatMap { (url, result) ->
            result.getOrNull()?.plugins.orEmpty().map { url to it }
        },
        BuildConfig.VERSION_CODE,
        Build.VERSION.SDK_INT
    )

    private fun category(title: Int) = PreferenceCategory(requireContext()).also {
        it.layoutResource = R.layout.settings_category_header_layout
        it.title = getString(title)
        it.isIconSpaceReserved = false
        preferenceScreen.addPreference(it)
    }

    private fun info(text: String) = Preference(requireContext()).apply {
        summary = text
        isSelectable = false
        isIconSpaceReserved = false
        isSingleLineTitle = false
    }

    private fun refreshRepositories(localOnly: Boolean = false) {
        val context = requireContext().applicationContext
        if (!PluginManager.isEnabled(context) || !PluginManager.canManage(context)) {
            return
        }
        val urls = PluginManager.getRepositories(context)
            .filter { !localOnly || PluginManager.isLocalRepository(it) }
        if (localOnly && urls.isEmpty()) return
        repositoryFetch?.dispose()
        refreshing = true
        rebuild()
        repositoryFetch = Single.fromCallable {
            urls.associateWith { url -> runCatching { PluginManager.fetchRepository(context, url) } }
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
            .subscribe({ result ->
                if (!isAdded) return@subscribe
                refreshing = false
                repositories = (if (localOnly) repositories + result else result)
                    .filterKeys { it in PluginManager.getRepositories(requireContext()) }
                rebuild()
            }, {
                refreshing = false
                if (isAdded) rebuild()
            })
    }

    private fun confirmInstall(repoUrl: String, entry: PluginRepository.Entry) {
        if (entry.isNsfw && !PluginNsfwPreferences.isVisible(requireContext())) return
        if (PluginManager.requiresLocalPackage(repoUrl, entry)) {
            sourceActions.chooseLocalPackage(repoUrl, entry)
            return
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(entry.name)
            .setMessage(getString(R.string.plugins_direct_install_warning, entry.name, repoUrl))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.install) { _, _ -> install(repoUrl, entry) }
            .show()
    }

    private fun install(repoUrl: String, entry: PluginRepository.Entry) {
        if (PluginManager.requiresLocalPackage(repoUrl, entry)) {
            sourceActions.chooseLocalPackage(repoUrl, entry)
            return
        }
        val context = requireContext().applicationContext
        performInstall(entry) { PluginManager.install(context, repoUrl, entry) }
    }

    private fun installWithUpdateSource(repoUrl: String, entry: PluginRepository.Entry, source: PluginUpdateSource?) {
        val context = requireContext().applicationContext
        performInstall(entry) { PluginManager.install(context, repoUrl, entry, source) }
    }

    private fun installLocal(source: String, entry: PluginRepository.Entry, uri: Uri) {
        val context = requireContext().applicationContext
        performInstall(entry) {
            val input = context.contentResolver.openInputStream(uri) ?: error(context.getString(R.string.plugins_local_catalog_mismatch))
            input.use {
                PluginManager.prepareLocalPackage(context, it).use { prepared ->
                    PluginManager.installLocalPackage(context, source, entry, prepared)
                }
            }
        }
    }

    private fun performInstall(entry: PluginRepository.Entry, action: () -> Unit) {
        val context = requireContext().applicationContext
        if (busy || !PluginManager.isEnabled(context) || !PluginManager.canManage(context)) return
        if (entry.isNsfw && !PluginNsfwPreferences.isVisible(context) &&
            PluginManager.getInstalled(context).none { it.pluginId == entry.pluginId && it.publicKey == entry.publicKey }
        ) {
            return
        }
        installing = true
        rebuild()
        Toast.makeText(context, getString(R.string.plugin_installing, entry.name), Toast.LENGTH_SHORT).show()
        val installingProfileId = org.schabi.newpipe.profiles.ProfileManager.getActiveProfileId(context)
        disposables.add(
            Single.fromCallable {
                action()
                org.schabi.newpipe.util.ServiceVisibility.onPluginInstalled(context, installingProfileId, entry.pluginId)
            }
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({
                    installing = false
                    if (!isAdded) return@subscribe
                    rebuild()
                    PluginUpdateCoordinator.initialize(context)
                    showRestartHint()
                }, { e ->
                    installing = false
                    if (!isAdded) return@subscribe
                    rebuild()
                    sourceActions.showError(getString(R.string.plugin_install_failed, entry.name, e.message ?: e.javaClass.simpleName))
                })
        )
    }

    private fun showInstalledActions(
        plugin: PluginManager.InstalledPlugin,
        updateAvailable: Boolean,
        localUpdate: Pair<String, PluginRepository.Entry>?
    ) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        PluginManager.getLoadDiagnostics(plugin.pluginId)?.let { report ->
            actions += getString(R.string.plugin_startup_details) to {
                PluginStartupFailureDialog.show(this, report)
            }
        }
        if (updateAvailable) {
            actions += getString(R.string.plugin_update) to {
                if (localUpdate != null) {
                    install(localUpdate.first, localUpdate.second)
                } else {
                    PluginUpdateDialogFragment.show(parentFragmentManager, pluginId = plugin.pluginId)
                }
            }
        }
        actions += getString(R.string.plugin_updates_check_now) to {
            PluginUpdateDialogFragment.show(parentFragmentManager, checkNow = !updates.checking, pluginId = plugin.pluginId)
            refreshRepositories()
        }
        actions += getString(R.string.plugin_updates_sources) to { sourceActions.showUpdateSources(plugin) }
        val serviceId = PluginManager.getInstalled(requireContext())
            .firstOrNull { it.pluginId == plugin.pluginId }
            ?.let { installedPluginServiceId(plugin.pluginId) ?: PluginManager.isolatedServiceId(plugin.pluginId) }
        if (serviceId != null && PluginManager.settingsManifest(serviceId)?.let {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || it.settings.isNotEmpty() || it.login != null
            } == true
        ) {
            actions += getString(R.string.settings) to {
                parentFragmentManager.beginTransaction()
                    .replace(R.id.settings_fragment_holder, PluginServiceSettingsFragment.newInstance(serviceId))
                    .addToBackStack(null)
                    .commit()
            }
        }
        actions += getString(R.string.plugin_uninstall) to {
            MaterialAlertDialogBuilder(requireContext())
                .setMessage(getString(R.string.plugin_uninstall_confirm, plugin.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.plugin_uninstall) { _, _ ->
                    runCatching { PluginManager.uninstall(requireContext(), plugin.pluginId) }
                        .onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() }
                    rebuild()
                    showRestartHint()
                }
                .show()
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(plugin.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }

    private fun installedPluginServiceId(pluginId: String): Int? = org.schabi.newpipe.extractor.ServiceList.all()
        .firstOrNull { PluginManager.getLoadedManifest(it.serviceId)?.pluginId == pluginId }
        ?.serviceId

    private fun showRestartHint() {
        val view = view ?: return
        if (restartSnackbar?.isShown == true) {
            return
        }
        restartSnackbar = Snackbar.make(view, R.string.plugin_restart_required, Snackbar.LENGTH_INDEFINITE)
            .setAction(R.string.plugin_restart) { NavigationHelper.restartApp(requireActivity()) }
            .also { it.show() }
    }
}
