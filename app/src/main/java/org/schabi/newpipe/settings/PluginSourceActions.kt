/*
 * SPDX-FileCopyrightText: 2026 WizeStream contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.settings

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.InputStream
import org.bouncycastle.util.encoders.Hex
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.DialogEditTextBinding
import org.schabi.newpipe.extractor.plugin.PluginException
import org.schabi.newpipe.extractor.plugin.PluginPackage
import org.schabi.newpipe.extractor.plugin.PluginRepository
import org.schabi.newpipe.plugin.PluginInstallPolicy
import org.schabi.newpipe.plugin.PluginManager
import org.schabi.newpipe.plugin.PluginNsfwPreferences
import org.schabi.newpipe.plugin.PluginSourceResolver
import org.schabi.newpipe.plugin.PluginUpdateSource
import org.schabi.newpipe.plugin.PreparedLocalPluginCatalog
import org.schabi.newpipe.plugin.ResolvedPluginSource
import org.schabi.newpipe.util.external_communication.ShareUtils

/** Source selection and consent only. The shared installer verifies every selected package. */
internal class PluginSourceActions(
    private val fragment: Fragment,
    private val knownRepositories: () -> Map<String, Result<PluginRepository>>,
    private val onChanged: () -> Unit,
    private val onBusyChanged: () -> Unit,
    private val installRemote: (String, PluginRepository.Entry) -> Unit,
    private val installLocal: (String, PluginRepository.Entry, Uri) -> Unit,
    private val resolve: (String) -> List<ResolvedPluginSource> = {
        PluginSourceResolver.resolve(it, PluginManager::fetchSourceText)
    },
    private val openInput: (Uri) -> InputStream = {
        fragment.requireContext().contentResolver.openInputStream(it)
            ?: throw PluginException("Cannot read the selected file")
    },
    private val installRemoteWithUpdates: ((String, PluginRepository.Entry, PluginUpdateSource?) -> Unit)? = null
) {
    private enum class Picker { REPOSITORY, PACKAGE, COMPANION }

    /** Only document references and checksums survive recreation; package bytes never enter saved state. */
    private data class Request(
        val picker: Picker,
        val packageUri: Uri? = null,
        val initialPackageSha256: String? = null,
        val source: String? = null,
        val pluginId: String? = null,
        val sha256: String? = null,
        val publicKey: String? = null
    )

    private data class LocalChoice(
        val source: String,
        val entry: PluginRepository.Entry,
        val label: String
    )

    private data class LocalInspection(val packageUri: Uri, val sha256: String, val choices: List<LocalChoice>)

    private val work = CompositeDisposable()
    private val dialogs = mutableSetOf<AlertDialog>()
    private var request: Request? = null
    private var working = false
    val isBusy: Boolean get() = working || request != null

    private val repositoryPicker = fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        receiveDocument(Picker.REPOSITORY, it)
    }
    private val packagePicker = fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        receiveDocument(Picker.PACKAGE, it)
    }
    private val companionPicker = fragment.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        receiveDocument(Picker.COMPANION, it)
    }

    fun showAddRepository() = showUrlDialog(addRepository = true)

    fun showInstallFromProject() = showUrlDialog(addRepository = false)

    fun showUpdateSources(plugin: PluginManager.InstalledPlugin) {
        if (isBusy || !canAct()) return
        val direct = PluginManager.getDirectUpdateSources(fragment.requireContext())
            .filter { it.pluginId == plugin.pluginId && it.publicKey == plugin.publicKey }
        val detail = direct.joinToString("\n") { it.source.projectUrl ?: it.source.catalogUrl }
            .ifEmpty { fragment.getString(R.string.plugin_updates_source_none) }
        val builder = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(fragment.getString(R.string.plugin_updates_sources) + " · " + plugin.name)
            .setMessage(fragment.getString(R.string.plugin_updates_sources_summary) + "\n\n" + detail)
            .setPositiveButton(R.string.plugin_updates_add_source) { _, _ -> showUpdateSourceUrl(plugin) }
            .setNegativeButton(R.string.cancel, null)
        if (direct.isNotEmpty()) {
            builder.setNeutralButton(R.string.plugin_updates_remove_source) { _, _ ->
                if (canAct()) {
                    show(
                        MaterialAlertDialogBuilder(fragment.requireContext())
                            .setMessage(fragment.getString(R.string.plugin_updates_source_remove_confirm, plugin.name))
                            .setNegativeButton(R.string.cancel, null)
                            .setPositiveButton(R.string.delete) { _, _ ->
                                if (canAct()) {
                                    runCatching { PluginManager.revokeUpdateSource(fragment.requireContext(), plugin.pluginId) }
                                        .onSuccess { onChanged() }
                                        .onFailure { showError(it.message.orEmpty()) }
                                }
                            }.create()
                    )
                }
            }
        }
        show(builder.create())
    }

    private fun showUpdateSourceUrl(plugin: PluginManager.InstalledPlugin) {
        if (!canAct()) return
        val binding = DialogEditTextBinding.inflate(fragment.layoutInflater)
        binding.dialogEditText.hint = fragment.getString(R.string.plugins_source_url_hint)
        binding.dialogEditText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        if (!PluginManager.isLocalRepository(plugin.repositoryUrl)) binding.dialogEditText.setText(plugin.repositoryUrl)
        val dialog = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.plugin_updates_add_source)
            .setView(PluginSourceDialogContent.urlInput(fragment.requireContext(), R.string.plugin_updates_source_help, binding.root))
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.plugins_source_continue, null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            binding.dialogEditText.setSingleLine(true)
            binding.dialogEditText.imeOptions = EditorInfo.IME_ACTION_GO
            binding.dialogEditText.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    true
                } else {
                    false
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!canAct()) return@setOnClickListener
                val url = binding.dialogEditText.text.toString().trim()
                if (runCatching { PluginInstallPolicy.requireHttps(url) }.isFailure) {
                    binding.dialogEditText.error = fragment.getString(R.string.plugins_source_https_only)
                    return@setOnClickListener
                }
                dialog.dismiss()
                background({ resolve(url) }) { sources ->
                    val matching = sources.filter { source ->
                        source.entries.any { entry ->
                            entry.pluginId == plugin.pluginId && entry.publicKey == plugin.publicKey &&
                                runCatching {
                                    val digest = Hex.decode(entry.sha256)
                                    digest.size == 32 && PluginPackage.verifySignature(digest, entry.signature, plugin.publicKey)
                                }.getOrDefault(false)
                        }
                    }
                    if (matching.isEmpty()) {
                        showError(fragment.getString(R.string.plugin_updates_source_missing))
                    } else {
                        choose(fragment.getString(R.string.plugins_choose_repository), matching, { it.repository.url }) { resolved ->
                            val source = resolved.updateSource ?: PluginUpdateSource(resolved.repository.url)
                            show(
                                MaterialAlertDialogBuilder(fragment.requireContext())
                                    .setTitle(R.string.plugin_updates_add_source)
                                    .setMessage(fragment.getString(R.string.plugin_updates_source_confirm, source.projectUrl ?: source.catalogUrl, plugin.name))
                                    .setNegativeButton(R.string.cancel, null)
                                    .setPositiveButton(R.string.plugin_updates_source_approve) { _, _ ->
                                        if (canAct()) {
                                            runCatching { PluginManager.approveUpdateSource(fragment.requireContext(), plugin, source) }
                                                .onSuccess { onChanged() }
                                                .onFailure { showError(it.message.orEmpty()) }
                                        }
                                    }.create()
                            )
                        }
                    }
                }
            }
        }
        show(dialog)
    }

    fun addRepository(url: String) {
        if (isBusy || !canAct()) return
        resolveUrl(url, addRepository = true)
    }

    fun chooseLocalPackage(source: String? = null, entry: PluginRepository.Entry? = null) {
        if (isBusy || !canAct()) return
        launch(Request(Picker.PACKAGE, source = source, pluginId = entry?.pluginId, sha256 = entry?.sha256, publicKey = entry?.publicKey))
    }

    fun saveState(outState: Bundle) {
        request?.let {
            outState.putBundle(
                STATE_KEY,
                Bundle().apply {
                    putString("picker", it.picker.name)
                    putString("package", it.packageUri?.toString())
                    putString("package_hash", it.initialPackageSha256)
                    putString("source", it.source)
                    putString("plugin", it.pluginId)
                    putString("hash", it.sha256)
                    putString("publisher", it.publicKey)
                }
            )
        }
    }

    fun restoreState(savedState: Bundle?) {
        val state = savedState?.getBundle(STATE_KEY) ?: return
        val picker = runCatching { Picker.valueOf(state.getString("picker").orEmpty()) }.getOrNull() ?: return
        request = Request(
            picker,
            state.getString("package")?.let(Uri::parse),
            state.getString("package_hash"),
            state.getString("source"),
            state.getString("plugin"),
            state.getString("hash"),
            state.getString("publisher")
        )
    }

    fun onDestroyView() {
        work.clear()
        working = false
        // A pending system picker is restored separately. An unaccepted dialog is canceled.
        dialogs.toList().forEach(AlertDialog::dismiss)
        dialogs.clear()
    }

    private fun showUrlDialog(addRepository: Boolean) {
        if (isBusy || !canAct()) return
        val binding = DialogEditTextBinding.inflate(fragment.layoutInflater)
        binding.dialogEditText.hint = fragment.getString(R.string.plugins_source_url_hint)
        binding.dialogEditText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val builder = MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(if (addRepository) R.string.plugins_add_repository else R.string.plugins_install_project)
            .setView(
                PluginSourceDialogContent.urlInput(
                    fragment.requireContext(),
                    if (addRepository) R.string.plugins_add_repository_help else R.string.plugins_install_project_help,
                    binding.root
                )
            )
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.plugins_source_continue, null)
        if (addRepository) {
            builder.setNeutralButton(R.string.plugins_from_storage) { _, _ ->
                if (canAct()) launch(Request(Picker.REPOSITORY))
            }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            binding.dialogEditText.setSingleLine(true)
            binding.dialogEditText.imeOptions = EditorInfo.IME_ACTION_GO
            binding.dialogEditText.setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                    true
                } else {
                    false
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!canAct()) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val url = binding.dialogEditText.text.toString().trim()
                val validation = runCatching { PluginInstallPolicy.requireHttps(url) }
                if (validation.isFailure) {
                    binding.dialogEditText.error = fragment.getString(R.string.plugins_source_https_only)
                    return@setOnClickListener
                }
                dialog.dismiss()
                resolveUrl(url, addRepository)
            }
        }
        show(dialog)
    }

    private fun resolveUrl(url: String, addRepository: Boolean) {
        background({ resolve(url) }) { sources ->
            choose(
                fragment.getString(R.string.plugins_choose_repository),
                sources,
                { "${it.repository.name}\n${it.repository.url}" }
            ) { source ->
                if (addRepository) {
                    confirmRepository(source.repository)
                } else {
                    chooseRemotePlugin(source)
                }
            }
        }
    }

    private fun confirmRepository(repository: PluginRepository, local: PreparedLocalPluginCatalog? = null) {
        if (!canAct()) return
        val source = local?.source ?: repository.url
        if (source in PluginManager.getRepositories(fragment.requireContext())) {
            message(fragment.getString(R.string.plugins_repository_already_added))
            return
        }
        val label = if (local != null) fragment.getString(R.string.plugins_local_repository_source, local.name) else source
        val accept = {
            background({
                val context = fragment.requireContext().applicationContext
                requireAccess()
                if (local != null) {
                    PluginManager.addLocalRepository(context, local)
                } else {
                    PluginManager.addRepository(context, source)
                }
            }) { onChanged() }
        }
        // The built-in identity is the exact catalog URL, never the untrusted display name.
        if (source == PluginManager.BUILTIN_REPOSITORY) {
            accept()
            return
        }
        show(
            MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(R.string.plugins_unofficial_repository_title)
                .setMessage(fragment.getString(R.string.plugins_unofficial_repository_warning, repository.name, label))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.plugins_add_repository) { _, _ -> if (canAct()) accept() }
                .create()
        )
    }

    private fun chooseRemotePlugin(source: ResolvedPluginSource) {
        val entries = visibleEntries(source.entries)
        choose(fragment.getString(R.string.plugins_choose_plugin), entries, ::entryLabel) { entry ->
            val label = "${source.repository.url}\n${entry.packageUrl}"
            val updateSource = source.updateSource
            if (updateSource == null || installRemoteWithUpdates == null) {
                confirmDirectInstall(entry, label) { installRemote(source.repository.url, entry) }
            } else {
                confirmRemoteInstall(entry, label, updateSource) { approved ->
                    installRemoteWithUpdates.invoke(source.repository.url, entry, approved)
                }
            }
        }
    }

    private fun confirmRemoteInstall(
        entry: PluginRepository.Entry,
        label: String,
        source: PluginUpdateSource,
        accept: (PluginUpdateSource?) -> Unit
    ) {
        if (!canChoose(entry)) return
        val context = fragment.requireContext()
        val follow = MaterialCheckBox(context).apply {
            id = R.id.plugin_update_source_follow
            setText(R.string.plugin_updates_source_follow)
            isChecked = true
        }
        val content = PluginSourceDialogContent.confirmation(
            context,
            fragment.getString(R.string.plugins_direct_install_warning, entryLabel(entry), label),
            follow,
            context.getString(R.string.plugin_updates_source, source.projectUrl ?: source.catalogUrl)
        )
        show(
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.plugins_direct_install_title)
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.install) { _, _ ->
                    if (canChoose(entry)) accept(source.takeIf { follow.isChecked })
                }
                .create()
        )
    }

    private fun launch(next: Request) {
        if (!canAct()) return
        request = next
        onBusyChanged()
        try {
            when (next.picker) {
                Picker.REPOSITORY -> repositoryPicker.launch(arrayOf("*/*"))
                Picker.PACKAGE -> packagePicker.launch(arrayOf("*/*"))
                Picker.COMPANION -> companionPicker.launch(arrayOf("*/*"))
            }
        } catch (error: Exception) {
            request = null
            onBusyChanged()
            showError(fragment.getString(R.string.plugins_file_picker_failed, error.message ?: error.javaClass.simpleName))
        }
    }

    private fun receiveDocument(picker: Picker, uri: Uri?) {
        val selected = request
        if (selected?.picker != picker) return
        request = null
        if (!canAct()) return
        onBusyChanged()
        if (uri == null) return
        when (picker) {
            Picker.REPOSITORY -> background({
                openInput(uri).use { PluginManager.prepareLocalCatalog(it, displayName(uri)) }
            }) { catalog -> confirmRepository(catalog.repository, catalog) }

            Picker.PACKAGE -> inspectPackage(uri, selected, null)

            Picker.COMPANION -> selected.packageUri?.let { inspectPackage(it, selected, uri) }
        }
    }

    private fun inspectPackage(packageUri: Uri, selected: Request, catalogUri: Uri?) {
        val context = fragment.requireContext().applicationContext
        val repositories = knownRepositories().toMap()
        background({
            val fileName = displayName(packageUri)
            openInput(packageUri).use { input ->
                PluginManager.prepareLocalPackage(context, input).use { prepared ->
                    val catalog = catalogUri?.let { uri ->
                        openInput(uri).use { PluginManager.prepareLocalCatalog(it, displayName(uri)) }
                    }
                    val selectedRepository = if (catalog == null && selected.source != null) {
                        PluginManager.fetchRepository(context, selected.source)
                    } else {
                        null
                    }
                    val choices = when {
                        catalog != null -> catalog.entries.filter(prepared::matches).map {
                            LocalChoice(catalog.source, it, "${catalog.name}\n$fileName")
                        }

                        selectedRepository != null -> {
                            selectedRepository.plugins.filter {
                                it.pluginId == selected.pluginId && it.sha256 == selected.sha256 &&
                                    it.publicKey == selected.publicKey && prepared.matches(it)
                            }.map { LocalChoice(selected.source!!, it, "${selectedRepository.name}\n$fileName") }
                        }

                        else -> repositories.flatMap { (source, result) ->
                            result.getOrNull()?.let { repository ->
                                repository.plugins.filter(prepared::matches).map {
                                    val label = if (PluginManager.isLocalRepository(source)) repository.name else source
                                    LocalChoice(source, it, "$label\n$fileName")
                                }
                            }.orEmpty()
                        }
                    }.distinctBy { listOf(it.entry.pluginId, it.entry.sha256, it.entry.publicKey) }
                    if (choices.isEmpty() && (catalog != null || selected.source != null)) {
                        throw PluginException(
                            PluginImportDiagnostics.catalogMismatch(
                                context,
                                prepared,
                                fileName,
                                catalogUri?.let(::displayName) ?: selectedRepository!!.name,
                                catalog?.entries ?: selectedRepository!!.plugins,
                                selected.initialPackageSha256
                            )
                        )
                    }
                    LocalInspection(packageUri, prepared.sha256, choices)
                }
            }
        }) { inspection ->
            if (inspection.choices.isEmpty()) {
                show(
                    MaterialAlertDialogBuilder(fragment.requireContext())
                        .setTitle(R.string.plugins_choose_companion_title)
                        .setMessage(R.string.plugins_choose_companion_message)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.plugins_choose_index) { _, _ ->
                            if (canAct()) {
                                launch(Request(Picker.COMPANION, packageUri = packageUri, initialPackageSha256 = inspection.sha256))
                            }
                        }
                        .create()
                )
            } else {
                val visible = visibleEntries(inspection.choices.map { it.entry }).toSet()
                choose(
                    fragment.getString(R.string.plugins_choose_plugin),
                    inspection.choices.filter { it.entry in visible },
                    { entryLabel(it.entry) + "\n" + it.label }
                ) { choice ->
                    val label = fragment.getString(R.string.plugins_local_file_source, choice.label)
                    confirmDirectInstall(choice.entry, label) {
                        installLocal(choice.source, choice.entry, inspection.packageUri)
                    }
                }
            }
        }
    }

    private fun confirmDirectInstall(entry: PluginRepository.Entry, label: String, accept: () -> Unit) {
        if (!canChoose(entry)) return
        show(
            MaterialAlertDialogBuilder(fragment.requireContext())
                .setTitle(R.string.plugins_direct_install_title)
                .setMessage(fragment.getString(R.string.plugins_direct_install_warning, entryLabel(entry), label))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.install) { _, _ -> if (canChoose(entry)) accept() }
                .create()
        )
    }

    private fun visibleEntries(entries: List<PluginRepository.Entry>): List<PluginRepository.Entry> {
        val context = fragment.requireContext()
        val showNsfw = PluginNsfwPreferences.isVisible(context)
        return entries.filter { !it.isNsfw || showNsfw }
    }

    private fun canChoose(entry: PluginRepository.Entry): Boolean = canAct() && (!entry.isNsfw || PluginNsfwPreferences.isVisible(fragment.requireContext()))

    private fun entryLabel(entry: PluginRepository.Entry): String = "${entry.name} ${entry.versionName}\n${entry.pluginId}"

    private fun <T> choose(title: String, items: List<T>, label: (T) -> String, accept: (T) -> Unit) {
        if (!canAct()) return
        when (items.size) {
            0 -> showError(fragment.getString(R.string.plugins_source_no_plugins))

            1 -> accept(items.single())

            else -> show(
                MaterialAlertDialogBuilder(fragment.requireContext())
                    .setTitle(title)
                    .setItems(items.map(label).toTypedArray()) { _, which -> if (canAct()) accept(items[which]) }
                    .setNegativeButton(R.string.cancel, null)
                    .create()
            )
        }
    }

    private fun <T : Any> background(task: () -> T, accept: (T) -> Unit) {
        if (!canAct()) return
        working = true
        onBusyChanged()
        work.add(
            Single.fromCallable {
                requireAccess()
                task()
            }.subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ result ->
                    working = false
                    if (canAct()) {
                        onBusyChanged()
                        accept(result)
                    }
                }, { error ->
                    working = false
                    if (canAct()) {
                        onBusyChanged()
                        showError(fragment.getString(R.string.plugins_source_failed, error.message ?: error.javaClass.simpleName))
                    }
                })
        )
    }

    private fun requireAccess() {
        val context = fragment.requireContext()
        if (!PluginManager.isEnabled(context)) throw PluginException(context.getString(R.string.plugins_source_disabled))
        if (!PluginManager.canManage(context)) throw PluginException(context.getString(R.string.plugins_parent_access))
    }

    private fun canAct(): Boolean {
        if (!fragment.isAdded || fragment.view == null) return false
        return runCatching { requireAccess() }.onFailure {
            message(it.message ?: fragment.getString(R.string.plugins_source_disabled))
        }.isSuccess
    }

    private fun displayName(uri: Uri): String = runCatching {
        fragment.requireContext().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: fragment.getString(R.string.plugins_from_storage)

    private fun show(dialog: AlertDialog) {
        dialogs += dialog
        dialog.setOnDismissListener { dialogs -= dialog }
        dialog.show()
    }

    fun showError(message: String) {
        if (!fragment.isAdded || fragment.view == null) return
        val context = fragment.requireContext()
        val details = "$message\n\n${PluginImportDiagnostics.environment(context)}"
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.plugins_error_title)
            .setMessage(details)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.plugins_error_copy, null)
            .create()
        dialog.setOnShowListener {
            dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                ShareUtils.copyToClipboard(context, details)
            }
        }
        show(dialog)
    }

    private fun message(text: String) {
        fragment.context?.let { Toast.makeText(it, text, Toast.LENGTH_LONG).show() }
    }

    private companion object {
        const val STATE_KEY = "plugin_source_picker"
    }
}
